package md.alpinebox

import android.content.Context
import android.net.ConnectivityManager
import java.io.File

/** QEMU inside the APK: programs in the native library folder, libraries and firmware in assets. */
class Engine(private val c: Context) {
    private val base = File(c.filesDir, "qemu")
    val libs = File(base, "lib")
    val data = File(base, "share")
    val run = File(c.cacheDir, "run") // sockets and resolv.conf; short path on purpose

    fun binary(name: String) = File(c.applicationInfo.nativeLibraryDir, "libqemu_$name.so")

    /** Unpacks libraries and firmware after install or update. */
    fun prepare() {
        run.mkdirs()
        val stamp = File(base, "stamp")
        val version = c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime.toString()
        if (stamp.exists() && stamp.readText() == version) return
        base.deleteRecursively()
        unpack("qemu", base)
        check(libs.isDirectory) { "This APK was built without QEMU. Run scripts/fetch_qemu.py before building." }
        stamp.writeText(version)
    }

    private fun unpack(asset: String, to: File) {
        val children = c.assets.list(asset).orEmpty()
        if (children.isEmpty()) {
            to.parentFile?.mkdirs()
            c.assets.open(asset).use { i -> to.outputStream().use { i.copyTo(it) } }
        } else children.forEach { unpack("$asset/$it", File(to, it)) }
    }

    fun process(binary: String, args: List<String>): ProcessBuilder {
        writeDns()
        return ProcessBuilder(listOf(binary(binary).path) + args).directory(run).redirectErrorStream(true).apply {
            environment()["LD_LIBRARY_PATH"] = "${libs.path}:${c.applicationInfo.nativeLibraryDir}"
            environment()["TMPDIR"] = c.cacheDir.path
            environment()["HOME"] = c.filesDir.path
        }
    }

    /** The network code of QEMU reads DNS servers from resolv.conf in its working folder. */
    private fun writeDns() {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val servers = cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.mapNotNull { it.hostAddress }
            ?.filter { '%' !in it }.orEmpty()
        File(run, "resolv.conf").writeText((servers + "8.8.8.8").joinToString("") { "nameserver $it\n" })
    }

    fun img(vararg args: String) {
        val p = process("img", args.toList()).start()
        val text = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "qemu-img failed: ${text.take(300)}" }
    }
}
