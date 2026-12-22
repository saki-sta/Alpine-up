package md.alpinebox.core

import java.io.*

/** Small VNC (RFB 3.8) client with the two QEMU extensions: scancode keys and audio. */
class Rfb(input: InputStream, output: OutputStream, private val listener: Listener) {
    interface Listener {
        fun resize(width: Int, height: Int)
        /** Pixels are ARGB, row by row, [width] * [height]. */
        fun frame(pixels: IntArray, width: Int, height: Int)
        fun audio(pcm: ByteArray) {}
    }

    private val inp = DataInputStream(BufferedInputStream(input, 1 shl 16))
    private val out = DataOutputStream(BufferedOutputStream(output))
    private var w = 0
    private var h = 0
    private var fb = IntArray(0)
    private var audioOn = false

    fun connect(wantAudio: Boolean) {
        val version = ByteArray(12); inp.readFully(version)
        send { write("RFB 003.008\n".toByteArray()) }
        val types = ByteArray(inp.readUnsignedByte()); inp.readFully(types)
        if (1.toByte() !in types) throw IOException("VNC: no usable security type")
        send { writeByte(1) }
        if (inp.readInt() != 0) throw IOException("VNC: refused")
        send { writeByte(1) }
        val width = inp.readUnsignedShort(); val height = inp.readUnsignedShort()
        skip(16); skip(inp.readInt())
        setSize(width, height)
        send { // SetPixelFormat: 32 bit little endian, 0x00RRGGBB
            writeByte(0); writeByte(0); writeShort(0)
            writeByte(32); writeByte(24); writeByte(0); writeByte(1)
            writeShort(255); writeShort(255); writeShort(255)
            writeByte(16); writeByte(8); writeByte(0); writeByte(0); writeShort(0)
        }
        val enc = mutableListOf(1, 0, -223, -258)
        if (wantAudio) enc.add(-259)
        send { writeByte(2); writeByte(0); writeShort(enc.size); enc.forEach { writeInt(it) } }
        request(false)
    }

    /** Reads server messages until the connection closes. */
    fun run() {
        while (true) {
            when (val type = inp.readUnsignedByte()) {
                0 -> update()
                1 -> { skip(3); val n = inp.readUnsignedShort(); skip(n * 6) }
                2 -> {}
                3 -> { skip(3); skip(inp.readInt()) }
                255 -> serverAudio()
                else -> throw IOException("VNC: unknown message $type")
            }
        }
    }

    private fun update() {
        skip(1)
        var resized = false
        var painted = false
        repeat(inp.readUnsignedShort()) {
            val x = inp.readUnsignedShort(); val y = inp.readUnsignedShort()
            val rw = inp.readUnsignedShort(); val rh = inp.readUnsignedShort()
            when (val encoding = inp.readInt()) {
                0 -> { raw(x, y, rw, rh); painted = true }
                1 -> { copy(inp.readUnsignedShort(), inp.readUnsignedShort(), x, y, rw, rh); painted = true }
                -223 -> { setSize(rw, rh); resized = true }
                -258 -> {}
                -259 -> if (!audioOn) {
                    audioOn = true
                    send { writeByte(255); writeByte(1); writeShort(2); writeByte(3); writeByte(2); writeInt(44100) }
                    send { writeByte(255); writeByte(1); writeShort(0) }
                }
                else -> throw IOException("VNC: unknown encoding $encoding")
            }
        }
        if (painted) listener.frame(fb, w, h)
        request(!resized)
    }

    private fun serverAudio() {
        inp.readUnsignedByte()
        if (inp.readUnsignedShort() == 2) {
            val data = ByteArray(inp.readInt()); inp.readFully(data); listener.audio(data)
        }
    }

    private fun setSize(width: Int, height: Int) {
        w = width; h = height; fb = IntArray(width * height) { BLACK }
        listener.resize(width, height)
    }

    private fun raw(x: Int, y: Int, rw: Int, rh: Int) {
        val row = ByteArray(rw * 4)
        for (j in 0 until rh) {
            inp.readFully(row)
            var p = (y + j) * w + x
            var i = 0
            repeat(rw) {
                fb[p++] = BLACK or ((row[i + 2].toInt() and 255) shl 16) or
                    ((row[i + 1].toInt() and 255) shl 8) or (row[i].toInt() and 255)
                i += 4
            }
        }
    }

    private fun copy(sx: Int, sy: Int, dx: Int, dy: Int, rw: Int, rh: Int) {
        val rows = if (sy < dy) (rh - 1 downTo 0) else (0 until rh)
        for (j in rows) System.arraycopy(fb, (sy + j) * w + sx, fb, (dy + j) * w + dx, rw)
    }

    private fun request(incremental: Boolean) = send {
        writeByte(3); writeByte(if (incremental) 1 else 0)
        writeShort(0); writeShort(0); writeShort(w); writeShort(h)
    }

    fun key(scancode: Int, down: Boolean) = send {
        writeByte(255); writeByte(0); writeShort(if (down) 1 else 0); writeInt(0); writeInt(scancode)
    }

    fun type(text: String) {
        for (ch in text) {
            val (code, shift) = Keys.forChar(ch) ?: continue
            if (shift) key(Keys.SHIFT, true)
            key(code, true); key(code, false)
            if (shift) key(Keys.SHIFT, false)
            Thread.sleep(8) // the guest keyboard queue is small
        }
    }

    /** buttons: 1 = left, 4 = right. */
    fun pointer(x: Int, y: Int, buttons: Int) = send {
        writeByte(5); writeByte(buttons)
        writeShort(x.coerceIn(0, maxOf(0, w - 1))); writeShort(y.coerceIn(0, maxOf(0, h - 1)))
    }

    private fun send(block: DataOutputStream.() -> Unit) = synchronized(out) { out.block(); out.flush() }

    private fun skip(n: Int) {
        var left = n
        val buf = ByteArray(4096)
        while (left > 0) { val c = minOf(left, buf.size); inp.readFully(buf, 0, c); left -= c }
    }

    private companion object { const val BLACK = -0x1000000 }
}
