package md.alpinebox

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import md.alpinebox.core.VmConfig
import java.io.File
import java.util.Properties
import java.util.UUID

/** One folder per machine: config, disk, ISO, USB stick, UEFI variables. */
data class Project(val dir: File, val config: VmConfig) {
    val disk get() = File(dir, "disk.qcow2")
    val iso get() = File(dir, "cd.iso")
    val usb get() = File(dir, "usb.qcow2")
    val vars get() = File(dir, "vars.qcow2")
    val saved get() = File(dir, "suspended")
    fun size() = dir.listFiles().orEmpty().sumOf { it.length() }
}

object Store {
    private fun root(c: Context) = File(c.filesDir, "vms").apply { mkdirs() }

    fun list(c: Context): List<Project> = root(c).listFiles().orEmpty().mapNotNull { dir ->
        runCatching {
            val p = Properties()
            File(dir, "config.properties").inputStream().use(p::load)
            Project(dir, VmConfig.from(p))
        }.getOrNull()
    }.sortedBy { it.config.name.lowercase() }

    fun newProject(c: Context, config: VmConfig) = Project(File(root(c), UUID.randomUUID().toString().take(8)), config)

    fun write(p: Project) {
        p.dir.mkdirs()
        File(p.dir, "config.properties").outputStream().use { p.config.toProperties().store(it, null) }
    }

    fun delete(p: Project) { p.dir.deleteRecursively() }

    fun clone(c: Context, p: Project, progress: (Float) -> Unit) {
        val names = list(c).map { it.config.name }.toSet()
        var name = "${p.config.name} copy"
        var n = 2
        while (name in names) name = "${p.config.name} copy ${n++}"
        val copy = newProject(c, p.config.copy(name = name))
        val files = p.dir.listFiles().orEmpty().filter { it.name != "config.properties" }
        val total = files.sumOf { it.length() }.coerceAtLeast(1)
        require(c.filesDir.usableSpace > total) { "Not enough free storage for a copy." }
        copy.dir.mkdirs()
        try {
            var done = 0L
            for (f in files) f.inputStream().use { input ->
                File(copy.dir, f.name).outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        out.write(buf, 0, r); done += r; progress(done.toFloat() / total)
                    }
                }
            }
            write(copy) // written last: an unfinished copy never shows up in the list
        } catch (e: Exception) { copy.dir.deleteRecursively(); throw e }
    }

    fun displayName(c: Context, uri: Uri): String =
        c.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "image.iso"

    /** QEMU cannot open Android document links, so the file is copied into the project. */
    fun import(c: Context, uri: Uri, target: File, progress: (Float) -> Unit) {
        val size = c.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        require(size < 0 || c.filesDir.usableSpace > size) { "Not enough free storage for this file." }
        val tmp = File(target.path + ".tmp")
        try {
            c.contentResolver.openInputStream(uri)!!.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var done = 0L
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        out.write(buf, 0, r); done += r
                        if (size > 0) progress(done.toFloat() / size)
                    }
                }
            }
            check(tmp.renameTo(target)) { "Could not store the file." }
        } finally { tmp.delete() }
    }
}
