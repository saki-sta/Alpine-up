package md.alpinebox

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import md.alpinebox.core.Arch
import md.alpinebox.core.VmConfig
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF55E0FF))) { App() } }
    }

    fun immersive(on: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}

private enum class Page { HOME, PROJECTS, MENU }

/** The values of the "New project" form. */
class Form {
    var id by mutableStateOf<Project?>(null) // set when an existing project is open
    var name by mutableStateOf("")
    var arch by mutableStateOf(Arch.X86)
    var ram by mutableIntStateOf(0)
    var cpus by mutableIntStateOf(2)
    var disk by mutableIntStateOf(8)
    var ssd by mutableStateOf(true)
    var uefi by mutableStateOf(false)
    var vga by mutableIntStateOf(16)
    var acpi by mutableStateOf(true)
    var sound by mutableStateOf(true)
    var network by mutableStateOf(true)
    var usb by mutableStateOf(true)
    var legacy by mutableStateOf(false)
    var iso by mutableStateOf<Uri?>(null)
    var usbFile by mutableStateOf<Uri?>(null)
    var isoName by mutableStateOf("")
    var usbName by mutableStateOf("")

    fun load(p: Project) {
        val c = p.config
        id = p; name = c.name; arch = c.arch; ram = c.ramMb; cpus = c.cpus; disk = c.diskGb; ssd = c.ssd
        uefi = c.uefi; vga = c.vgaMb; acpi = c.acpi; sound = c.sound; network = c.network; usb = c.usb; legacy = c.legacy
        iso = null; usbFile = null; isoName = c.isoName; usbName = if (p.usb.exists()) "stored" else ""
    }

    fun config() = VmConfig(name.trim(), arch, ram, cpus, disk, ssd, uefi || arch == Arch.ARM64, vga, acpi, sound, network, usb, isoName, legacy)
}

@Composable
private fun App() {
    val activity = LocalContext.current as MainActivity
    var page by remember { mutableStateOf(Page.HOME) }
    var form by remember { mutableStateOf(Form()) }
    var help by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(false) }

    LaunchedEffect(Session.running) { activity.immersive(Session.running) }
    BackHandler(help || errors || (!Session.running && page != Page.HOME)) {
        if (help || errors) { help = false; errors = false } else page = Page.HOME
    }

    Box(Modifier.fillMaxSize().background(Sky)) {
        Image(painterResource(R.drawable.bg), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (Session.running) VmScreen({ help = true }, { errors = true })
        else Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 720.dp)) {
                when (page) {
                    Page.HOME -> {
                        Spacer(Modifier.height((LocalConfiguration.current.screenHeightDp * 0.46f).dp))
                        Win {
                            Title("ALPINE BOX")
                            Buttons {
                                Btn("Create project", Modifier.weight(1f)) { form = Form(); page = Page.MENU }
                                Btn("My projects", Modifier.weight(1f)) { page = Page.PROJECTS }
                            }
                            Buttons { Btn("Exit", Modifier.weight(1f)) { activity.finishAndRemoveTask() } }
                            Buttons {
                                Btn("Support", Modifier.weight(1f)) { help = true }
                                Btn("Errors", Modifier.weight(1f)) { errors = true }
                            }
                        }
                    }
                    Page.PROJECTS -> Projects(onBack = { page = Page.HOME }) { form.load(it); page = Page.MENU
                        Session.message = if (it.saved.exists()) "A saved state exists. Press Start to continue." else "Project opened. Press Start." }
                    Page.MENU -> Menu(form, { page = Page.HOME }, { help = true }, { errors = true })
                }
            }
        }
        if (help) Support(form) { help = false }
        if (errors) Errors { errors = false }
    }
}

@Composable
private fun Projects(onBack: () -> Unit, onOpen: (Project) -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<Float?>(null) }
    var note by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Project?>(null) }
    val list = remember(version) { Store.list(context) }
    Win {
        Title("My projects")
        if (list.isEmpty()) Txt("No projects yet.")
        list.forEach { p ->
            Txt("${p.config.name} (${p.config.arch.label}, ${if (p.config.ramMb == 0) "Auto" else "${p.config.ramMb} MB"}, " +
                "${p.size() / 1048576} MB stored${if (p.saved.exists()) ", saved state" else ""})")
            Buttons {
                Btn("Open", Modifier.weight(1f)) { if (busy == null) onOpen(p) }
                Btn("Clone", Modifier.weight(1f)) {
                    if (busy != null) return@Btn
                    busy = 0f; note = "Cloning..."
                    thread {
                        note = runCatching { Store.clone(context, p) { busy = it } }
                            .fold({ "Cloned." }, { "Clone failed: ${it.message}" })
                        busy = null; version++
                    }
                }
                Btn(if (confirm == p) "Sure?" else "Delete", Modifier.weight(1f)) {
                    if (busy != null) return@Btn
                    if (confirm == p) { Store.delete(p); confirm = null; version++ } else confirm = p
                }
            }
        }
        busy?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
        if (note.isNotEmpty()) Txt(note)
        Buttons { Btn("Back", Modifier.weight(1f)) { if (busy == null) onBack() } }
    }
}

@Composable
private fun Menu(f: Form, onBack: () -> Unit, onHelp: () -> Unit, onErrors: () -> Unit) {
    val context = LocalContext.current
    var hardware by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Float?>(null) }
    val pickIso = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) { f.iso = it; f.isoName = Store.displayName(context, it) }
    }
    val pickUsb = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) { f.usbFile = it; f.usbName = Store.displayName(context, it) }
    }

    fun start(run: Boolean) {
        if (busy != null) return
        val cfg = f.config()
        val old = f.id
        if (cfg.name.isEmpty()) { Session.message = "Please enter a project name first. It is required."; return }
        if (Store.list(context).any { it.config.name == cfg.name && it.dir != old?.dir }) {
            Session.message = "A project with this name already exists."; return
        }
        if (f.iso == null && old?.iso?.exists() != true && old?.disk?.exists() != true) {
            Session.message = "Choose an ISO file first."; return
        }
        if (cfg.arch == Arch.X86 && Regex("x86_64|amd64|x64|arm64|aarch64", RegexOption.IGNORE_CASE).containsMatchIn(cfg.isoName)) {
            Session.message = "This looks like a 64-bit image. Press 64-bit or ARM64."; return
        }
        val p = if (old == null) Store.newProject(context, cfg) else old.copy(config = cfg)
        busy = 0f
        thread {
            try {
                // A changed machine cannot continue from a state saved on other hardware.
                if (old != null && (old.config.copy(name = cfg.name) != cfg || f.iso != null || f.usbFile != null)) p.saved.delete()
                if (old != null && old.config.arch != cfg.arch) p.vars.delete()
                p.dir.mkdirs()
                f.iso?.let { Session.message = "Copying the ISO..."; Store.import(context, it, p.iso) { v -> busy = v } }
                f.usbFile?.let { uri ->
                    Session.message = "Preparing the USB drive..."
                    val raw = java.io.File(p.dir, "usb.raw")
                    Store.import(context, uri, raw) { v -> busy = v }
                    val engine = Engine(context).apply { prepare() }
                    engine.img("convert", "-O", "qcow2", raw.path, p.usb.path)
                    raw.delete()
                }
                Store.write(p)
                f.id = p; f.iso = null; f.usbFile = null
                Session.message = "Project \"${cfg.name}\" saved."
                if (run) android.os.Handler(context.mainLooper).post { Session.start(context, p) }
            } catch (e: Exception) {
                if (old == null) p.dir.deleteRecursively()
                Session.message = "Could not save: ${e.message}"
            }
            busy = null
        }
    }

    Win {
        Title(if (f.id == null) "New project" else "Project")
        Field(f.name, "Project name (required)", Modifier.fillMaxWidth()) { f.name = it }
        Buttons { Btn(if (f.isoName.isEmpty()) "Choose ISO file" else "ISO: ${f.isoName}", Modifier.weight(1f)) { pickIso.launch(arrayOf("*/*")) } }
        Buttons {
            Arch.entries.forEach { a -> Btn(a.label, Modifier.weight(1f), f.arch == a) { f.arch = a; if (a == Arch.ARM64) f.uefi = true } }
        }
        val phone = remember { Session.phoneRamMb(context) }
        val sizes = listOf(0 to "Auto", 512 to "512 MB") +
            listOf(1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 60).map { it * 1024 to "$it GB" }
        Select("Memory", sizes, f.ram) { f.ram = it }
        if (f.ram > phone * 6 / 10) Txt("This phone has $phone MB. The machine will get at most ${phone * 6 / 10} MB.", size = 13)
        Btn((if (hardware) "▾ " else "▸ ") + "Hardware", Modifier.fillMaxWidth()) { hardware = !hardware }
        if (hardware) {
            val cores = Runtime.getRuntime().availableProcessors()
            Select("CPU cores", (1..cores).map { it to "$it" }, f.cpus) { f.cpus = it }
            Select("Hard disk", listOf(0 to "None") + listOf(2, 8, 16, 32, 64, 128).map { it to "$it GB" }, f.disk) { f.disk = it }
            if (f.id?.disk?.exists() == true) Txt("The disk already exists and keeps its size.", size = 13)
            Select("Disk type", listOf(true to "SSD", false to "HDD"), f.ssd) { f.ssd = it }
            if (f.arch != Arch.ARM64) Select("Firmware", listOf(false to "BIOS", true to "UEFI"), f.uefi) { f.uefi = it }
            else Txt("Firmware: UEFI")
            if (f.arch != Arch.ARM64) Select("Video memory", listOf(8, 16, 32, 64).map { it to "$it MB" }, f.vga) { f.vga = it }
            if (f.arch != Arch.ARM64) Check("Old system (IDE): old Windows, TempleOS", f.legacy) { f.legacy = it }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Check("ACPI", f.acpi) { f.acpi = it }
                Check("Sound", f.sound) { f.sound = it }
                Check("Network", f.network) { f.network = it }
                Check("USB", f.usb) { f.usb = it }
            }
            if (f.usb) Btn(if (f.usbName.isEmpty()) "USB drive image (optional)" else "USB drive: ${f.usbName}", Modifier.fillMaxWidth()) {
                pickUsb.launch(arrayOf("*/*"))
            }
        }
        busy?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
        Buttons {
            Btn("Start", Modifier.weight(1f)) { start(true) }
            Btn("Save", Modifier.weight(1f)) { start(false) }
            Btn("Back", Modifier.weight(1f)) { if (busy == null) onBack() }
        }
        Buttons {
            Btn("Support", Modifier.weight(1f), onClick = onHelp)
            Btn("Errors", Modifier.weight(1f), onClick = onErrors)
        }
        Txt(Session.message)
    }
}

@Composable
private fun Support(f: Form, onClose: () -> Unit) {
    val context = LocalContext.current
    var bug by remember { mutableStateOf("") }
    var done by remember { mutableStateOf("Paste the report into the chat with Claude and we will try to fix it.") }
    Overlay {
        Title("Support")
        Field(bug, "Describe what is not working", Modifier.fillMaxWidth(), lines = 5) { bug = it }
        Buttons {
            Btn("Copy report", Modifier.weight(1f)) {
                val report = (listOf("Alpine box: problem", bug, "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                    "RAM: ${Session.phoneRamMb(context)} MB", "Machine: ${f.config()}", "Log:") + Session.log).joinToString("\n")
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("report", report))
                done = "Copied. Paste it into the chat with Claude."
            }
            Btn("Close", Modifier.weight(1f), onClick = onClose)
        }
        Txt(done)
    }
}

private val knownErrors = listOf(
    "This APK was built without QEMU" to "The build skipped the QEMU download. Build again with GitHub Actions and check the step \"Download QEMU\".",
    "The emulator stopped" to "Open Support, copy the report and send it. The last lines of the log name the reason.",
    "Cannot allocate memory" to "Choose less memory or Auto, and close other apps.",
    "Everything is very slow" to "Phones run the system by software emulation (no KVM). Use a light system such as Alpine, Lubuntu or an old Windows, and wait several minutes for the first boot.",
    "The machine closes in the background" to "Android stops heavy background programs. Keep the app open, and turn off battery saving for Alpine box.",
    "This kernel requires an x86-64 CPU" to "A 64-bit system was started in 32-bit mode. Press 64-bit.",
    "No bootable device" to "The file is not a bootable ISO, or it is for another processor. ARM64 needs an arm64 image; 32-bit and 64-bit need x86 images.",
    "UEFI shell instead of the system" to "The ISO does not support UEFI for this processor. Try BIOS, or another image.",
    "Windows 11 does not start" to "It needs TPM and much more speed. It is not supported.",
    "No internet inside the system" to "Turn Network on. Inside the system use DHCP. Ping does not work in this network mode; test with a web page.",
    "A USB flash drive or other device is not visible" to "Android does not give QEMU direct access to physical USB devices without root. Copy an image of the drive and choose it as the USB drive.",
    "Some letters are not typed" to "The keyboard field sends a US layout. Switch the layout inside the system for other languages.",
)

@Composable
private fun Errors(onClose: () -> Unit) {
    var open by remember { mutableIntStateOf(-1) }
    Overlay {
        Title("Errors")
        knownErrors.forEachIndexed { i, (name, fix) ->
            Btn(name, Modifier.fillMaxWidth()) { open = if (open == i) -1 else i }
            if (open == i) Txt(fix, size = 14)
        }
        Buttons { Btn("Close", Modifier.weight(1f), onClick = onClose) }
    }
}

@Composable
private fun Overlay(content: @Composable ColumnScope.() -> Unit) =
    Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(indication = null, interactionSource = null) {}
        .safeDrawingPadding().padding(8.dp), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState())) { Win(fill = Color(0xF00A2A5C), content = content) }
    }
