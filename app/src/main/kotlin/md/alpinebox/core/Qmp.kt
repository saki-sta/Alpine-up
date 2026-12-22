package md.alpinebox.core

import java.io.*

/** Control channel of QEMU. Commands are synchronous. */
class Qmp(input: InputStream, output: OutputStream) {
    private val reader = input.bufferedReader()
    private val writer = output.bufferedWriter()

    init {
        reader.readLine() ?: throw IOException("QMP: no greeting")
        execute("""{"execute":"qmp_capabilities"}""")
    }

    @Synchronized
    fun execute(json: String): String {
        writer.write(json); writer.write("\n"); writer.flush()
        while (true) {
            val line = reader.readLine() ?: throw IOException("QMP: connection closed")
            if (line.startsWith("{\"return\"")) return line
            if (line.startsWith("{\"error\"")) throw IOException("QMP: $line")
        }
    }

    /** Runs a monitor command; these report problems as text. */
    private fun monitor(cmd: String) {
        val r = execute("""{"execute":"human-monitor-command","arguments":{"command-line":"$cmd"}}""")
        if (!Regex("""^\{"return":\s*""\}""").containsMatchIn(r)) throw IOException(r)
    }

    fun saveState() = monitor("savevm ${QemuArgs.SNAPSHOT}")
    fun dropState() = monitor("delvm ${QemuArgs.SNAPSHOT}")
    fun reset() { execute("""{"execute":"system_reset"}""") }
    fun quit() { runCatching { execute("""{"execute":"quit"}""") } }
}
