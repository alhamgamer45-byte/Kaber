package com.kabir.core

/**
 * Small, conservative command parser used only when the AI backend is unavailable.
 * It returns null whenever unsure.
 */
object OfflineIntents {
    private val OPEN = setOf("open", "kholo", "khol", "kholna", "chalao", "chalu", "launch", "खोलो", "खोल", "चलाओ")
    private val ON = setOf("on", "chalu", "jalao", "jala", "जलाओ", "चालू", "ऑन")
    private val OFF = setOf("off", "band", "bujhao", "bujha", "बंद", "बुझाओ", "ऑफ")
    private val UP = setOf("increase", "up", "badhao", "badha", "zyada", "बढ़ाओ", "बढ़ा", "ज़्यादा")
    private val DOWN = setOf("decrease", "down", "kam", "ghatao", "lower", "कम", "घटाओ")
    private val CALL = setOf("call", "phone", "dial", "कॉल", "फोन", "फ़ोन")
    private val FILLER = setOf(
        "hey", "hi", "kabir", "कबीर", "please", "plz", "karo", "kar", "do", "de", "lagao", "laga", "the", "my",
        "app", "ko", "को", "करो", "कर", "दो", "लगाओ", "mera", "meri", "mere", "zara", "ज़रा", "can", "you",
    )
    private val NEGATION = setOf("don't", "dont", "not", "never", "mat", "nahi", "nahin", "मत", "नहीं")
    private val QUESTION = setOf("how", "why", "what", "kaise", "kyun", "kyu", "कैसे", "क्यों")

    fun parse(input: String): Action? {
        val text = input.lowercase().replace(Regex("""[,.!?।]"""), " ").replace("%", " percent ")
        val all = text.split(Regex("""\s+""")).filter { it.isNotBlank() }
        val words = all.filter { it !in setOf("hey", "kabir", "कबीर", "please") }
        if (words.isEmpty() || words.any { it in NEGATION }) return null
        val has = { set: Set<String> -> words.any { it in set } }
        val number = words.firstNotNullOfOrNull { it.toIntOrNull() }

        // Missions: only when "mission" is said, so ordinary commands are never captured.
        if (words.any { it == "mission" || it == "missions" || it == "मिशन" }) {
            return when {
                words.any { it == "pause" || it == "ruko" } -> Action.MissionControl(MissionOp.PAUSE)
                words.any { it == "resume" || it == "continue" || it == "jaari" } -> Action.MissionControl(MissionOp.RESUME)
                words.any { it == "cancel" || it == "stop" } -> Action.MissionControl(MissionOp.CANCEL)
                words.any { it == "retry" } -> Action.MissionControl(MissionOp.RETRY)
                words.any { it == "show" || it == "status" || it == "ongoing" || it == "list" } -> Action.MissionControl(MissionOp.STATUS)
                else -> null
            }
        }
        // "remember that ...": the user is asked to confirm before anything is saved.
        if (words.first() == "remember" && words.size >= 3) {
            val content = input.trim().substringAfter(Regex("""(?i)remember( that)?""").find(input)?.value ?: "remember").trim().trim('.', '!')
            if (content.isNotEmpty()) return Action.SaveMemory(MemoryCategory.infer(content), content.split(" ").take(4).joinToString(" "), content)
        }

        if (words.any { it == "battery" || it == "बैटरी" } && !has(OPEN) && !words.contains("settings")) return Action.Battery
        if (has(QUESTION)) return null
        if (words.contains("time") && (words.contains("what") || words.contains("batao") || words.size <= 2)) return Action.CurrentTime

        if (words.any { it in setOf("flashlight", "torch", "टॉर्च", "फ्लैशलाइट") }) {
            return Action.Flashlight(if (has(OFF)) TorchState.OFF else if (has(ON)) TorchState.ON else TorchState.TOGGLE)
        }
        if (words.any { it == "brightness" || it == "ब्राइटनेस" }) {
            return when {
                number != null && number in 0..100 -> Action.SetBrightness(number)
                has(UP) -> Action.AdjustBrightness(true, 20)
                has(DOWN) -> Action.AdjustBrightness(false, 20)
                else -> null
            }
        }
        if (words.any { it in setOf("volume", "आवाज़", "आवाज", "वॉल्यूम", "awaz", "awaaz") }) {
            val stream = when {
                words.contains("alarm") -> VolumeStream.ALARM
                words.contains("ring") || words.contains("ringtone") -> VolumeStream.RING
                words.contains("notification") -> VolumeStream.NOTIFICATION
                else -> VolumeStream.MEDIA
            }
            return when {
                words.contains("unmute") -> Action.AdjustVolume(stream, Direction.UNMUTE)
                words.contains("mute") -> Action.AdjustVolume(stream, Direction.MUTE)
                number != null && number in 0..100 -> Action.SetVolume(stream, number)
                has(UP) -> Action.AdjustVolume(stream, Direction.UP)
                has(DOWN) -> Action.AdjustVolume(stream, Direction.DOWN)
                else -> null
            }
        }
        if (words.any { it == "timer" || it == "टाइमर" } && number != null && number > 0) {
            val unit = when {
                words.any { it.startsWith("sec") || it == "सेकंड" } -> 1
                words.any { it.startsWith("hour") || it == "ghante" || it == "ghanta" || it == "घंटे" } -> 3600
                else -> 60
            }
            val seconds = number.toLong() * unit
            return if (seconds <= 86_400) Action.Timer(seconds.toInt(), "") else null
        }
        // Alarm times are ambiguous without AM/PM, so require an explicit marker.
        if (words.any { it == "alarm" || it == "अलार्म" }) {
            val m = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm|baje|बजे)""").find(text) ?: return null
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            val marker = m.groupValues[3]
            val morning = marker == "am" || words.any { it == "subah" || it == "morning" || it == "सुबह" }
            val evening = marker == "pm" || words.any { it in setOf("shaam", "sham", "raat", "evening", "night", "शाम", "रात") }
            if (!morning && !evening) return null
            if (hour !in 1..12 || minute !in 0..59) return null
            val night = words.any { it == "raat" || it == "night" || it == "रात" }
            hour = if (morning || (night && hour == 12)) hour % 12 else hour % 12 + 12
            return Action.Alarm(hour, minute, "")
        }

        if (words.size in 2..4 && words.first() in setOf("find", "search") && !words.contains("youtube")) {
            val name = words.drop(1).filter { it !in FILLER && it != "contact" }.joinToString(" ")
            if (name.isNotEmpty() && words.size <= 3) return Action.SearchContact(name)
        }
        if (words.contains("notification") && words.contains("settings")) return Action.OpenPanel(Panel.NOTIFICATIONS)
        if (has(CALL) && !words.contains("whatsapp")) {
            val name = words.filter { it !in CALL && it !in FILLER }.joinToString(" ")
            return if (name.isEmpty() || name.split(" ").size > 4) null else Action.Dial(Recipient(name, null))
        }
        if (has(OPEN)) {
            val name = words.filter { it !in OPEN && it !in FILLER }.joinToString(" ")
            if (name.isEmpty() || name.split(" ").size > 3) return null
            return when (name) {
                "camera", "कैमरा" -> Action.OpenScreen(Screen.CAMERA)
                "gallery", "गैलरी" -> Action.OpenScreen(Screen.GALLERY)
                "dialer" -> Action.OpenScreen(Screen.DIALER)
                "settings", "setting" -> Action.OpenPanel(Panel.SETTINGS)
                "wifi", "wi-fi" -> Action.OpenPanel(Panel.WIFI)
                "bluetooth" -> Action.OpenPanel(Panel.BLUETOOTH)
                else -> Action.OpenApp(name)
            }
        }
        return null
    }
}
