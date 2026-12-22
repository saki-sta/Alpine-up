package md.alpinebox.core

import java.util.Properties

enum class Arch(val label: String, val binary: String) {
    X86("32-bit", "i386"), X64("64-bit", "x86_64"), ARM64("ARM64", "aarch64")
}

data class VmConfig(
    val name: String,
    val arch: Arch = Arch.X86,
    val ramMb: Int = 0,          // 0 = Auto
    val cpus: Int = 2,
    val diskGb: Int = 8,         // 0 = no disk
    val ssd: Boolean = true,
    val uefi: Boolean = false,
    val vgaMb: Int = 16,
    val acpi: Boolean = true,
    val sound: Boolean = true,
    val network: Boolean = true,
    val usb: Boolean = true,
    val isoName: String = "",
    val legacy: Boolean = false, // old systems: i440fx with IDE
) {
    fun toProperties() = Properties().also {
        it["name"] = name; it["arch"] = arch.name; it["ram"] = "$ramMb"; it["cpus"] = "$cpus"
        it["disk"] = "$diskGb"; it["ssd"] = "$ssd"; it["uefi"] = "$uefi"; it["vga"] = "$vgaMb"
        it["acpi"] = "$acpi"; it["sound"] = "$sound"; it["network"] = "$network"; it["usb"] = "$usb"
        it["iso"] = isoName; it["legacy"] = "$legacy"
    }

    companion object {
        fun from(p: Properties) = VmConfig(
            name = p.getProperty("name", "VM"),
            arch = Arch.valueOf(p.getProperty("arch", "X86")),
            ramMb = p.getProperty("ram", "0").toInt(),
            cpus = p.getProperty("cpus", "2").toInt(),
            diskGb = p.getProperty("disk", "0").toInt(),
            ssd = p.getProperty("ssd", "true").toBoolean(),
            uefi = p.getProperty("uefi", "false").toBoolean(),
            vgaMb = p.getProperty("vga", "16").toInt(),
            acpi = p.getProperty("acpi", "true").toBoolean(),
            sound = p.getProperty("sound", "true").toBoolean(),
            network = p.getProperty("network", "true").toBoolean(),
            usb = p.getProperty("usb", "true").toBoolean(),
            isoName = p.getProperty("iso", ""),
            legacy = p.getProperty("legacy", "false").toBoolean(),
        )

        /** RAM really given to the guest. A phone cannot give more than about 60% of its memory. */
        fun effectiveRam(requested: Int, phoneMb: Int): Int {
            val max = (phoneMb * 6 / 10).coerceAtLeast(256)
            val wanted = if (requested == 0) (phoneMb / 4).coerceIn(256, 4096) else requested
            return wanted.coerceAtMost(max)
        }
    }
}
