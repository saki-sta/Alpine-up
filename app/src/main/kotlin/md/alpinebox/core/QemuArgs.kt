package md.alpinebox.core

/** Files of one VM. Null means "not attached". */
data class VmFiles(
    val disk: String? = null,
    val iso: String? = null,
    val usbImage: String? = null,
    val firmwareCode: String? = null,
    val firmwareVars: String? = null,
    val dataDir: String? = null,
    val vncSocket: String,
    val qmpSocket: String,
)

object QemuArgs {
    const val SNAPSHOT = "alpine"

    /** QEMU uses ',' as a separator inside options, a literal comma is written twice. */
    private fun esc(path: String) = path.replace(",", ",,")

    fun build(c: VmConfig, f: VmFiles, ramMb: Int, resume: Boolean = false): List<String> {
        val a = mutableListOf<String>()
        fun add(vararg s: String) { a.addAll(s) }
        val arm = c.arch == Arch.ARM64
        val old = c.legacy && !arm // IDE, UHCI USB and devices that old systems have drivers for

        f.dataDir?.let { add("-L", it) }
        add("-nodefaults", "-name", c.name.replace(',', ' '))
        var machine = if (arm) "virt" else "${if (old) "pc" else "q35"},acpi=${if (c.acpi || c.uefi) "on" else "off"}"
        if (!arm && c.sound) machine += ",pcspk-audiodev=snd0" // the PC speaker beeper
        add("-machine", machine)
        add("-accel", "tcg,tb-size=256", "-cpu", if (old && c.arch == Arch.X86) "pentium3" else "max")
        add("-m", "$ramMb", "-smp", "${c.cpus}")

        if (arm || c.uefi) {
            requireNotNull(f.firmwareCode) { "UEFI firmware is missing" }
            requireNotNull(f.firmwareVars) { "UEFI variable store is missing" }
            add("-drive", "if=pflash,unit=0,format=raw,readonly=on,file=${esc(f.firmwareCode)}")
            add("-drive", "if=pflash,unit=1,format=qcow2,file=${esc(f.firmwareVars)}")
        }

        add("-device", if (arm) "virtio-gpu-pci" else "VGA,vgamem_mb=${c.vgaMb}")

        // USB controller. The tablet gives a touch-friendly absolute pointer.
        val needUsb = c.usb || arm
        if (needUsb) {
            if (old) add("-device", "piix3-usb-uhci,id=usb", "-device", "usb-tablet") // the PS/2 keyboard is built in
            else add("-device", "qemu-xhci,id=xhci", "-device", "usb-tablet", "-device", "usb-kbd")
        }

        if (arm) add("-device", "virtio-scsi-pci,id=scsi")

        // Disk first, then CD: an empty disk is skipped, an installed system boots by itself.
        f.disk?.let {
            add("-drive", "if=none,id=hd,format=qcow2,discard=unmap,file=${esc(it)}")
            val rate = if (c.ssd) 1 else 7200
            add("-device", (if (arm) "scsi-hd" else "ide-hd,bus=ide.0") + ",drive=hd,rotation_rate=$rate,bootindex=1")
        }
        f.iso?.let {
            add("-drive", "if=none,id=cd,format=raw,media=cdrom,readonly=on,file=${esc(it)}")
            add("-device", (if (arm) "scsi-cd" else "ide-cd,bus=ide.1") + ",drive=cd,bootindex=2")
        }
        if (needUsb) f.usbImage?.let {
            add("-drive", "if=none,id=stick,format=qcow2,file=${esc(it)}")
            add("-device", "usb-storage,drive=stick,removable=on,bootindex=3")
        }
        add("-boot", "menu=on")

        if (c.network) {
            add("-netdev", "user,id=net0")
            add("-device", (if (arm) "virtio-net-pci" else if (old) "rtl8139" else "e1000") + ",netdev=net0,romfile=")
        }

        if (c.sound) {
            add("-audiodev", "none,id=snd0")
            if (old) add("-device", "sb16,audiodev=snd0")
            else if (c.arch == Arch.X86) add("-device", "AC97,audiodev=snd0")
            else add("-device", "intel-hda", "-device", "hda-output,audiodev=snd0")
        }

        add("-vnc", "unix:${esc(f.vncSocket)}" + if (c.sound) ",audiodev=snd0" else "")
        add("-qmp", "unix:${esc(f.qmpSocket)},server=on,wait=off")
        if (resume) add("-loadvm", SNAPSHOT)
        return a
    }
}
