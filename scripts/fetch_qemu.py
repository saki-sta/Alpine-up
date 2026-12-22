#!/usr/bin/env python3
"""Downloads QEMU for Android ARM64 (Termux packages) and puts it into the app.

Programs go to jniLibs (Android only runs programs from there), their libraries and
the firmware go to assets. Needs: dpkg-deb, readelf. Run from the project folder.
"""
import hashlib, os, re, shutil, subprocess, sys, tempfile, urllib.request
from pathlib import Path

REPO = os.environ.get("TERMUX_REPO", "https://packages.termux.dev/apt/termux-main")
PACKAGES = ["qemu-system-x86-64-headless", "qemu-system-i386-headless",
            "qemu-system-aarch64-headless", "qemu-common", "qemu-utils"]
PREFIX = "data/data/com.termux/files/usr"
PROGRAMS = {"qemu-system-x86_64": "libqemu_x86_64.so", "qemu-system-i386": "libqemu_i386.so",
            "qemu-system-aarch64": "libqemu_aarch64.so", "qemu-img": "libqemu_img.so"}
ANDROID_LIBS = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so",
                "libOpenSLES.so", "libaaudio.so", "libEGL.so", "libGLESv2.so", "libmediandk.so"}
FIRMWARE = ["bios-256k.bin", "vgabios-stdvga.bin", "kvmvapic.bin",
            "edk2-x86_64-code.fd", "edk2-i386-code.fd", "edk2-i386-vars.fd",
            "edk2-aarch64-code.fd", "edk2-arm-vars.fd"]
DNS_OLD = b"/data/data/com.termux/files/usr/etc/resolv.conf"
DNS_NEW = b"resolv.conf"  # relative: the app writes it into QEMU's working folder


def get(url):
    with urllib.request.urlopen(url, timeout=300) as r:
        return r.read()


def index():
    pkgs = {}
    text = get(f"{REPO}/dists/stable/main/binary-aarch64/Packages").decode()
    for block in text.split("\n\n"):
        fields = dict(re.findall(r"^([A-Za-z0-9-]+): (.*)$", block, re.M))
        if "Package" in fields:
            pkgs[fields["Package"]] = fields
    return pkgs


def closure(pkgs):
    todo, seen = list(PACKAGES), []
    while todo:
        name = todo.pop(0)
        if name in seen:
            continue
        if name not in pkgs:
            if name in PACKAGES:
                sys.exit(f"Package {name} is not in the repository")
            continue  # virtual package
        seen.append(name)
        for dep in pkgs[name].get("Depends", "").split(","):
            dep = dep.split("|")[0].split("(")[0].strip()
            if dep:
                todo.append(dep)
    return seen


def needed(path):
    out = subprocess.run(["readelf", "-d", str(path)], capture_output=True, text=True, check=True).stdout
    return re.findall(r"\(NEEDED\).*\[(.+?)\]", out)


def main():
    project = Path(__file__).resolve().parent.parent
    jni = project / "app/src/main/jniLibs/arm64-v8a"
    assets = project / "app/src/main/assets/qemu"
    for d in (jni, assets):
        shutil.rmtree(d, ignore_errors=True)
        d.mkdir(parents=True)

    pkgs = index()
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp) / "root"
        root.mkdir()
        for name in closure(pkgs):
            info = pkgs[name]
            data = get(f"{REPO}/{info['Filename']}")
            if hashlib.sha256(data).hexdigest() != info["SHA256"]:
                sys.exit(f"Checksum mismatch: {name}")
            deb = Path(tmp) / "p.deb"
            deb.write_bytes(data)
            subprocess.run(["dpkg-deb", "-x", str(deb), str(root)], check=True)
            print(f"{name} {info['Version']}")

        usr = root / PREFIX
        libs = {}
        for f in sorted((usr / "lib").rglob("*.so*")):
            target = f.resolve()
            if target.is_file():
                libs.setdefault(f.name, target)

        todo = []
        for prog, out in PROGRAMS.items():
            src = usr / "bin" / prog
            if not src.is_file():
                sys.exit(f"Missing program: {prog}")
            shutil.copy(src, jni / out)
            todo += needed(src)

        (assets / "lib").mkdir()
        done, missing = set(), set()
        while todo:
            lib = todo.pop()
            if lib in done:
                continue
            done.add(lib)
            if lib in libs:
                shutil.copy(libs[lib], assets / "lib" / lib)
                todo += needed(libs[lib])
            elif lib not in ANDROID_LIBS:
                missing.add(lib)
        if missing:
            sys.exit(f"Libraries not found: {sorted(missing)}")

        slirp = [p for p in (assets / "lib").glob("libslirp.so*")]
        if not slirp:
            sys.exit("libslirp not found")
        for p in slirp:
            data = p.read_bytes()
            if DNS_OLD + b"\0" in data:
                p.write_bytes(data.replace(DNS_OLD + b"\0", DNS_NEW.ljust(len(DNS_OLD) + 1, b"\0")))
                print("DNS path patched")
            else:
                print("WARNING: DNS path not found in libslirp, check the network inside a VM")

        shutil.copytree(usr / "share/qemu", assets / "share", symlinks=False)
        absent = [f for f in FIRMWARE if not (assets / "share" / f).is_file()]
        if absent:
            sys.exit(f"Firmware not found: {absent}")

    size = sum(f.stat().st_size for d in (jni, assets) for f in d.rglob("*") if f.is_file())
    print(f"Done: {len(done)} libraries checked, {size // 1048576} MB")


if __name__ == "__main__":
    main()
