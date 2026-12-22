package md.alpinebox.core

/** XT scancodes in the form QEMU expects: extended (E0) keys have bit 0x80 set. */
object Keys {
    const val SHIFT = 0x2A
    const val ENTER = 0x1C

    fun fromHex(hex: String): Int =
        if (hex.startsWith("E0")) hex.substring(2).toInt(16) or 0x80 else hex.toInt(16)

    private val plain = HashMap<Char, Int>()
    private val shifted = HashMap<Char, Int>()

    init {
        fun row(start: Int, normal: String, upper: String) {
            normal.forEachIndexed { i, ch -> plain[ch] = start + i }
            upper.forEachIndexed { i, ch -> shifted[ch] = start + i }
        }
        row(0x02, "1234567890-=", "!@#$%^&*()_+")
        row(0x10, "qwertyuiop[]", "QWERTYUIOP{}")
        row(0x1E, "asdfghjkl;'`", "ASDFGHJKL:\"~")
        row(0x2B, "\\zxcvbnm,./", "|ZXCVBNM<>?")
        plain[' '] = 0x39; plain['\n'] = ENTER; plain['\t'] = 0x0F
    }

    /** Scancode and "needs Shift" for a character on a US keyboard, or null. */
    fun forChar(ch: Char): Pair<Int, Boolean>? =
        plain[ch]?.let { it to false } ?: shifted[ch]?.let { it to true }
}
