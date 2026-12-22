// Runs the core against a real QEMU on a Linux PC. See README, "Tests".
import md.alpinebox.core.*
import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.channels.*
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.concurrent.thread

val dir = File(System.getProperty("java.io.tmpdir"), "abx").apply { deleteRecursively(); mkdirs() }
var failed = 0
fun check(name: String, ok: Boolean, note: String = "") { println("${if (ok) "PASS" else "FAIL"}  $name $note"); if (!ok) failed++ }

fun open(path: String): Pair<InputStream, OutputStream> {
    var last: Exception? = null
    repeat(100) {
        try {
            val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
            ch.connect(UnixDomainSocketAddress.of(path))
            val i = object : InputStream() {
                override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 1) -1 else b[0].toInt() and 255 }
                override fun read(b: ByteArray, o: Int, l: Int) = ch.read(ByteBuffer.wrap(b, o, l))
            }
            val o = object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()))
                override fun write(b: ByteArray, off: Int, len: Int) { val bb = ByteBuffer.wrap(b, off, len); while (bb.hasRemaining()) ch.write(bb) }
            }
            return i to o
        } catch (e: Exception) { last = e; Thread.sleep(100) }
    }
    throw last!!
}

fun img(path: String, size: String) = ProcessBuilder("qemu-img", "create", "-q", "-f", "qcow2", path, size).inheritIO().start().waitFor()
fun convert(src: String, dst: String) = ProcessBuilder("qemu-img", "convert", "-f", "raw", "-O", "qcow2", src, dst).inheritIO().start().waitFor()

class Screen : Rfb.Listener {
    @Volatile var pixels = IntArray(0); @Volatile var w = 0; @Volatile var h = 0; @Volatile var audioBytes = 0; @Volatile var frames = 0
    override fun resize(width: Int, height: Int) { w = width; h = height }
    override fun frame(pixels: IntArray, width: Int, height: Int) { this.pixels = pixels.copyOf(); w = width; h = height; frames++ }
    override fun audio(pcm: ByteArray) { audioBytes += pcm.size }
    fun lit() = pixels.count { it != -0x1000000 }
    fun png(f: File) { val b = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB); b.setRGB(0, 0, w, h, pixels, 0, w); ImageIO.write(b, "png", f) }
}

class Vm(c: VmConfig, files: VmFiles, resume: Boolean = false) {
    val log = StringBuilder()
    val proc = ProcessBuilder(listOf("qemu-system-${c.arch.binary}") + QemuArgs.build(c, files, VmConfig.effectiveRam(c.ramMb, 2000), resume))
        .redirectErrorStream(true).start()
    init { thread(isDaemon = true) { proc.inputStream.bufferedReader().forEachLine { synchronized(log) { log.appendLine(it) } } } }
    val screen = Screen()
    val qmp: Qmp
    val rfb: Rfb
    init {
        try {
            qmp = open(files.qmpSocket).let { Qmp(it.first, it.second) }
            rfb = open(files.vncSocket).let { Rfb(it.first, it.second, screen) }
            rfb.connect(c.sound)
        } catch (e: Exception) { Thread.sleep(300); println(log); proc.destroyForcibly(); throw e }
        thread(isDaemon = true) { runCatching { rfb.run() }.onFailure { if (proc.isAlive) println("rfb: $it") } }
    }
    fun stop() { qmp.quit(); proc.waitFor() }
}

fun files(n: String, disk: String? = null, iso: String? = null, usb: String? = null, code: String? = null, vars: String? = null) =
    VmFiles(disk, iso, usb, code, vars, null, "$dir/$n.vnc", "$dir/$n.qmp")

fun main() {
    check("keys", Keys.fromHex("E048") == 0xC8 && Keys.forChar('a') == (0x1E to false) && Keys.forChar('?') == (0x35 to true))
    check("ram limit", VmConfig.effectiveRam(61440, 8000) == 4800 && VmConfig.effectiveRam(0, 8000) == 2000)
    val cfg = VmConfig("t, est", Arch.ARM64, 61440, 8, 64, false, true, 64, false, false, false, false, "a.iso")
    check("config save/load", VmConfig.from(cfg.toProperties()) == cfg)

    for (arch in listOf(Arch.X86, Arch.X64)) {
        val d = "$dir/${arch.name}.qcow2"; img(d, "64M")
        val stick = "$dir/${arch.name}-usb.qcow2"; img(stick, "16M")
        val c = VmConfig("test $arch", arch, 512, 2, 1)
        val f = files(arch.name, disk = d, usb = stick)
        val vm = Vm(c, f); Thread.sleep(9000)
        check("$arch BIOS picture", vm.screen.lit() > 500, "${vm.screen.w}x${vm.screen.h} lit=${vm.screen.lit()}")
        vm.screen.png(File(dir, "$arch.png"))
        val before = vm.screen.frames
        vm.rfb.key(1, true); vm.rfb.key(1, false); vm.rfb.type("Hi!\n"); vm.rfb.pointer(10, 10, 1); vm.rfb.pointer(10, 10, 0)
        vm.qmp.reset(); Thread.sleep(4000)
        check("$arch input + restart", vm.proc.isAlive && vm.screen.frames > before)
        vm.qmp.saveState()
        vm.stop()
        val again = Vm(c, f, resume = true); Thread.sleep(3000)
        check("$arch save and resume", again.proc.isAlive && again.screen.lit() > 100, "lit=${again.screen.lit()}")
        again.qmp.dropState(); again.stop()
    }

    // A real bootable ISO next to an empty disk: CD boot, sound, keyboard. Pass its path as a property.
    System.getProperty("iso")?.let { iso ->
        for (arch in listOf(Arch.X86, Arch.X64)) {
            val d = "$dir/iso${arch.name}.qcow2"; img(d, "64M")
            val vm = Vm(VmConfig("iso", arch, 256, 1, 1), files("iso" + arch.name, disk = d, iso = iso)); Thread.sleep(9000)
            val a = vm.screen.lit()
            vm.rfb.type("Hello World! 123"); Thread.sleep(1500)
            check("$arch empty disk -> boots ISO, keys reach guest", vm.screen.lit() > a + 100, "lit $a -> ${vm.screen.lit()}")
            check("$arch sound arrives", vm.screen.audioBytes > 10000, "bytes=${vm.screen.audioBytes}")
            vm.screen.png(File(dir, "iso-$arch.png"))
            vm.stop()
        }
    }

    // UEFI, x86_64 and ARM64 (firmware paths of Debian/Ubuntu packages)
    val fw = listOf(
        Triple(Arch.X64, "/usr/share/OVMF/OVMF_CODE_4M.fd", "/usr/share/OVMF/OVMF_VARS_4M.fd"),
        Triple(Arch.ARM64, "/usr/share/AAVMF/AAVMF_CODE.fd", "/usr/share/AAVMF/AAVMF_VARS.fd"))
    for ((arch, code, vars) in fw) {
        val d = "$dir/u${arch.name}.qcow2"; img(d, "64M")
        val v = "$dir/u${arch.name}-vars.qcow2"; convert(vars, v)
        val c = VmConfig("uefi", arch, 512, 2, 1, uefi = true)
        val f = files("u" + arch.name, disk = d, code = code, vars = v)
        val vm = Vm(c, f); Thread.sleep(if (arch == Arch.ARM64) 30000 else 20000)
        check("$arch UEFI picture", vm.screen.lit() > 500, "${vm.screen.w}x${vm.screen.h} lit=${vm.screen.lit()}")
        vm.screen.png(File(dir, "uefi-$arch.png"))
        runCatching { vm.qmp.saveState() }.let { check("$arch UEFI save state", it.isSuccess, it.exceptionOrNull()?.message ?: "") }
        vm.stop()
        val again = Vm(c, f, resume = true); Thread.sleep(5000)
        check("$arch UEFI resume", again.proc.isAlive && again.screen.w > 0)
        again.stop()
    }
    println(if (failed == 0) "ALL PASSED" else "$failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
