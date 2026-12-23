package com.mmlab.mmlens.domain

/** ما يُبرز من النص المقروء على الملصقات. */
enum class FactKind { BRAND, MODEL, SERIAL, VALUE, DATE }

data class Fact(val kind: FactKind, val value: String)

/** يستخرج الماركة والموديل والرقم التسلسلي والقيم الفنية والتواريخ من نص مقروء على الجهاز. */
object Facts {
    private val I = RegexOption.IGNORE_CASE
    private val SERIAL = Regex("""(?:\bS\s?/\s?N\b|\bSER(?:IAL)?\b\.?(?:\s*(?:NO|NUMBER|NR|NUM)\b\.?)?|الرقم التسلسلي)\s*[:#.]*\s*([A-Z0-9][A-Z0-9\-/]{3,})""", I)
    private val MODEL = Regex("""(?:\bMODEL\b(?:\s*(?:NO|NAME|NUMBER)\b\.?)?|\bMOD\b\.|\bTYPE\b|\bP\s?/\s?N\b|\bPART\s*(?:NO|NUMBER)\b\.?|الموديل|الطراز)\s*[:#.]*\s*([A-Z0-9][A-Z0-9\-/.]{1,}(?: [A-Z0-9\-/]*\d[A-Z0-9\-/]*)?)""", I)
    private const val UNITS = """kWh|Wh|kVA|VA|kW|MW|mW|W|kV|mV|VAC|VDC|V|mAh|Ah|mA|A|kHz|MHz|GHz|Hz|MPa|kPa|hPa|Pa|mbar|bar|psi|°\s?C|°\s?F|rpm|RPM|kΩ|MΩ|Ω|µF|uF|kg|mg|g|lbs?|ml|mL|L|mm|cm|km|m|lm|lx|dB|dBm|Nm|N|%"""
    private val VALUE = Regex("""(?<![\w.,/-])[~±]?\d+(?:[.,]\d+)?(?:\s?[-–~/]\s?\d+(?:[.,]\d+)?)?\s?(?:$UNITS)(?![\w/])""")
    private val IP = Regex("""\bIP\s?[0-6X][0-9X]K?\b""")
    private val DATE = Regex("""(?<![\d.,-])(?:(?:19|20)\d{2}[-/.](?:0?[1-9]|1[0-2])(?:[-/.](?:0?[1-9]|[12]\d|3[01]))?|(?:0?[1-9]|[12]\d|3[01])[-/.](?:0?[1-9]|1[0-2])[-/.](?:(?:19|20)\d{2}|\d{2})|(?:0?[1-9]|1[0-2])/(?:19|20)\d{2})(?![\d-])""")

    private val BRANDS = listOf(
        "Samsung", "LG", "Sony", "Panasonic", "Philips", "Siemens", "Bosch", "ABB", "Schneider", "Honeywell", "Danfoss", "Grundfos", "Wilo", "Ebara",
        "Pedrollo", "Mitsubishi", "Hitachi", "Toshiba", "Daikin", "Carrier", "Trane", "Gree", "Midea", "Haier", "Hisense", "TCL", "Xiaomi", "Huawei",
        "Apple", "Lenovo", "Dell", "HP", "ASUS", "Acer", "Intel", "AMD", "NVIDIA", "Canon", "Epson", "Brother", "Nikon", "Makita", "DeWalt", "Hilti",
        "Stanley", "Omron", "Allen-Bradley", "Eaton", "Legrand", "Fluke", "WIKA", "Endress+Hauser", "Emerson", "Yokogawa", "Parker", "Festo", "SMC",
        "Caterpillar", "Komatsu", "Cummins", "Perkins", "Toyota", "Hyundai", "Kia", "Honda", "Yamaha", "Ford", "BMW", "Mercedes-Benz", "Michelin",
        "Bridgestone", "SKF", "NSK", "FAG", "Shell", "Mobil", "Castrol", "Anker", "Logitech", "TP-Link", "Cisco", "Arduino", "Raspberry Pi", "Duracell", "Energizer", "Varta",
    )
    private val BRAND = BRANDS.map { it to Regex("""(?<![\w-])${Regex.escape(it)}(?![\w-])""", if (it.length <= 3) emptySet() else setOf(I)) }

    fun of(text: String): List<Fact> {
        if (text.isBlank()) return emptyList()
        val out = LinkedHashSet<Fact>()
        BRAND.forEach { (name, r) -> if (r.containsMatchIn(text)) out += Fact(FactKind.BRAND, name) }
        MODEL.findAll(text).forEach { out += Fact(FactKind.MODEL, it.groupValues[1].trimEnd('.', '-', '/')) }
        SERIAL.findAll(text).forEach { out += Fact(FactKind.SERIAL, it.groupValues[1].trimEnd('.', '-', '/')) }
        DATE.findAll(text).forEach { out += Fact(FactKind.DATE, it.value) }
        VALUE.findAll(text).forEach { out += Fact(FactKind.VALUE, it.value.trim()) }
        IP.findAll(text).forEach { out += Fact(FactKind.VALUE, it.value) }
        return out.take(16)
    }
}

/** روابط المتصفح. لا يُفتح شيء إلا بضغطة المستخدم. */
object Links {
    /** رابط ويب صريح داخل رمز، وإلا null. لا نقبل أي بروتوكول آخر. */
    fun web(code: String): String? {
        val s = code.trim()
        return when {
            s.any { it.isWhitespace() } -> null
            s.startsWith("https://", true) || s.startsWith("http://", true) -> s
            s.startsWith("www.", true) -> "https://$s"
            else -> null
        }
    }

    fun search(words: String) = "https://www.google.com/search?q=" + java.net.URLEncoder.encode(words.trim().take(200), "UTF-8")
}
