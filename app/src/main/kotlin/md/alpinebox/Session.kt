package md.alpinebox

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.LocalSocket
import android.net.LocalSocketAddress
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import md.alpinebox.core.*
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** The one running machine. It lives outside the screen, so it survives rotation and leaving the app. */
object Session {
    var running by mutableStateOf(false); private set
    var booting by mutableStateOf(false)
    var status by mutableStateOf("")
    var message by mutableStateOf("Choose an ISO file and press Start.")
    var bitmap by mutableStateOf<Bitmap?>(null); private set
    var frame by mutableIntStateOf(0); private set
    val log = mutableStateListOf<String>()

    private var process: Process? = null
    private var qmp: Qmp? = null
    private var rfb: Rfb? = null
    private var project: Project? = null
    /** Input goes through one thread: Android forbids socket writes on the screen thread. */
    private val input = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun say(line: String) = main.post { status = line; addLog(line) }
    private fun addLog(line: String) { log.add(line); while (log.size > 80) log.removeAt(0) }

    fun phoneRamMb(c: Context): Int {
        val info = ActivityManager.MemoryInfo()
        c.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return (info.totalMem / 1048576).toInt()
    }

    fun start(context: Context, p: Project) {
        if (running) return
        val c = context.applicationContext
        running = true; booting = true; bitmap = null; project = p; log.clear()
        say("Loading emulator...")
        ContextCompat.startForegroundService(c, Intent(c, VmService::class.java))
        thread {
            try { boot(c, p) } catch (e: Exception) {
                finish(c, "Could not start: ${e.message}")
            }
        }
    }

    private fun boot(c: Context, p: Project) {
        val engine = Engine(c).apply { prepare() }
        val cfg = p.config
        val resume = p.saved.exists()
        if (cfg.diskGb > 0 && !p.disk.exists()) engine.img("create", "-f", "qcow2", p.disk.path, "${cfg.diskGb}G")

        var code: File? = null
        if (cfg.uefi || cfg.arch == Arch.ARM64) {
            val (codeName, varsName) = when (cfg.arch) {
                Arch.X86 -> "edk2-i386-code.fd" to "edk2-i386-vars.fd"
                Arch.X64 -> "edk2-x86_64-code.fd" to "edk2-i386-vars.fd"
                Arch.ARM64 -> "edk2-aarch64-code.fd" to "edk2-arm-vars.fd"
            }
            code = File(engine.data, codeName)
            if (!p.vars.exists()) engine.img("convert", "-f", "raw", "-O", "qcow2", File(engine.data, varsName).path, p.vars.path)
        }

        val phone = phoneRamMb(c)
        val ram = VmConfig.effectiveRam(cfg.ramMb, phone)
        if (cfg.ramMb > ram) say("The phone has $phone MB, so the machine gets $ram MB instead of ${cfg.ramMb} MB.")

        val vnc = File(engine.run, "vnc").apply { delete() }
        val ctl = File(engine.run, "qmp").apply { delete() }
        val files = VmFiles(
            disk = p.disk.takeIf { cfg.diskGb > 0 }?.path,
            iso = p.iso.takeIf { it.exists() }?.path,
            usbImage = p.usb.takeIf { cfg.usb && it.exists() }?.path,
            firmwareCode = code?.path, firmwareVars = p.vars.takeIf { code != null }?.path,
            dataDir = engine.data.path, vncSocket = vnc.path, qmpSocket = ctl.path,
        )
        val proc = engine.process(cfg.arch.binary, QemuArgs.build(cfg, files, ram, resume)).start()
        process = proc
        thread { proc.inputStream.bufferedReader().forEachLine { say(it) } }
        thread {
            val exit = proc.waitFor()
            // A broken saved state must not block the machine for ever.
            if (resume && exit != 0) p.saved.delete()
            finish(c, if (exit == 0) "Machine powered off." else "The emulator stopped (code $exit). Open Support and copy the report.")
        }

        val control = connect(ctl, proc)
        qmp = Qmp(control.inputStream, control.outputStream)
        val screen = connect(vnc, proc)
        val client = Rfb(screen.inputStream, screen.outputStream, Display(cfg.sound))
        client.connect(cfg.sound)
        rfb = client
        if (resume) { qmp?.dropState(); p.saved.delete() } // one state is resumed only once
        say("Running, memory $ram MB. The first boot can take several minutes.")
        try { client.run() } catch (e: Exception) { if (proc.isAlive) say("Screen connection lost: ${e.message}") }
    }

    private fun connect(path: File, proc: Process): LocalSocket {
        repeat(300) {
            check(proc.isAlive) { "the emulator exited: " + log.lastOrNull().orEmpty() }
            val s = LocalSocket()
            try {
                s.connect(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM)); return s
            } catch (e: java.io.IOException) { s.close(); Thread.sleep(100) }
        }
        error("the emulator did not answer")
    }

    private fun finish(c: Context, text: String) = main.post {
        if (!running) return@post
        process?.destroy(); process = null; qmp = null; rfb = null
        running = false; booting = false; message = text; addLog(text)
        c.stopService(Intent(c, VmService::class.java))
    }

    fun key(scancode: Int, down: Boolean) = send { it.key(scancode, down) }
    fun pointer(x: Int, y: Int, buttons: Int) = send { it.pointer(x, y, buttons) }
    fun type(text: String) = send { it.type(text) }
    private fun send(block: (Rfb) -> Unit) { val r = rfb ?: return; input.execute { runCatching { block(r) } } }

    fun restart() = control { it.reset() }
    fun powerOff() {
        val q = qmp
        if (q == null) process?.destroy() else thread { q.quit() }
    }

    /** Saves memory and devices into the disks, then powers off. Start continues from the same place. */
    fun saveAndExit() = control {
        val p = project ?: return@control
        if (!p.disk.exists() && !p.vars.exists()) { say("Saving needs a hard disk."); return@control }
        say("Saving the machine, do not close the app...")
        it.saveState()
        p.saved.writeText("1")
        it.quit()
    }

    private fun control(block: (Qmp) -> Unit) {
        val q = qmp ?: return
        thread { runCatching { block(q) }.onFailure { say("Error: ${it.message}") } }
    }

    /** Draws frames into a bitmap and plays the sound that arrives over VNC. */
    private class Display(sound: Boolean) : Rfb.Listener {
        private var target: Bitmap? = null
        private val queue = ArrayBlockingQueue<ByteArray>(32) // full queue: drop, do not stall the picture
        @Volatile private var open = true
        init {
            if (sound) thread(isDaemon = true) {
                var track: AudioTrack? = null
                while (open) {
                    val data = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (data == null) { if (!running) open = false; continue }
                    val t = track ?: AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(44100)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setBufferSizeInBytes(44100).build().also { it.play(); track = it }
                    t.write(data, 0, data.size)
                }
                track?.release()
            }
        }

        override fun resize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            target = b
            main.post { bitmap = b }
        }

        override fun frame(pixels: IntArray, width: Int, height: Int) {
            val b = target ?: return
            b.setPixels(pixels, 0, width, 0, 0, width, height)
            main.post { frame++; booting = false }
        }

        override fun audio(pcm: ByteArray) { queue.offer(pcm) }
    }
}
