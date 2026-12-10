package com.kabir.core

object Levels {
    /** Never fully dark: 1 percent is the floor. */
    fun clampBrightness(percent: Int) = percent.coerceIn(1, 100)

    fun toRaw(percent: Int, min: Int, max: Int): Int =
        min + Math.round((max - min) * percent.coerceIn(0, 100) / 100.0).toInt()

    fun toPercent(raw: Int, min: Int, max: Int): Int =
        if (max <= min) 0 else Math.round((raw - min) * 100.0 / (max - min)).toInt().coerceIn(0, 100)
}

object AppMatcher {
    private val ALIASES = mapOf(
        "यूट्यूब" to "youtube", "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "वॉट्सऐप" to "whatsapp",
        "इंस्टाग्राम" to "instagram", "क्रोम" to "chrome", "सेटिंग" to "settings", "सेटिंग्स" to "settings",
        "कैमरा" to "camera", "गैलरी" to "gallery", "मैप्स" to "maps", "google maps" to "maps",
        "gallery" to "photos",
    )

    fun match(query: String, apps: List<InstalledApp>): List<InstalledApp> {
        val q = ContactMatcher.normalize(query)
        val direct = rank(q, apps)
        return direct.ifEmpty { ALIASES[q]?.let { rank(it, apps) }.orEmpty() }
    }

    private fun rank(q: String, apps: List<InstalledApp>): List<InstalledApp> {
        if (q.isEmpty()) return emptyList()
        fun flat(s: String) = ContactMatcher.normalize(s).replace(" ", "")
        val target = q.replace(" ", "")
        apps.filter { flat(it.label) == target }.let { if (it.isNotEmpty()) return it }
        apps.filter { ContactMatcher.normalize(it.label).split(" ").contains(q) }.let { if (it.isNotEmpty()) return it }
        return if (target.length < 3) emptyList() else apps.filter { flat(it.label).contains(target) }
    }
}

object MemoryPolicy {
    private val WORDS = Regex(
        """(?i)(password|passcode|\bpin\b|\botp\b|\bcvv\b|credit card|debit card|bank account|account number|\bupi\b|aadhaar|aadhar|passport|पासवर्ड|ओटीपी)""",
    )

    fun isSensitive(key: String, value: String): Boolean {
        val all = "$key $value"
        val longNumber = Regex("""\d(?:[ -]?\d){11,}""").containsMatchIn(all)
        return WORDS.containsMatchIn(all) || longNumber
    }
}
