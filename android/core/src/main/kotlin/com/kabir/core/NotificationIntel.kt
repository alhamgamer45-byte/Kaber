package com.kabir.core

data class NotifItem(val pkg: String, val app: String, val title: String, val text: String, val at: Long)

/** Notification access is opt-in per app: an app that isn't listed is never read, stored or sent anywhere. */
data class NotifPrefs(val enabled: Boolean = false, val allowedApps: Set<String> = emptySet(), val blockedWords: Set<String> = emptySet())

data class TaskCandidate(val text: String, val app: String, val source: NotifItem)

object NotificationIntel {
    private val OTP = Regex("""(?i)(\botp\b|one[- ]time|verification code|security code|login code|\bcode\b.{0,20}\b\d{4,8}\b|\b\d{4,8}\b.{0,20}\bcode\b|do not share|कोड|ओटीपी)""")
    private val MONEY = Regex("""(?i)(a/c|account|debited|credited|\bupi\b|balance|card ending|txn|transaction|₹\s?\d|\brs\.?\s?\d|\binr\b|netbanking|cvv)""")

    fun isSensitive(n: NotifItem, prefs: NotifPrefs = NotifPrefs()): Boolean {
        val all = "${n.title} ${n.text}"
        return OTP.containsMatchIn(all) || MONEY.containsMatchIn(all) || MemoryPolicy.isSensitive(n.title, n.text) ||
            prefs.blockedWords.any { it.isNotBlank() && all.contains(it, ignoreCase = true) }
    }

    /** Only these may be summarized or uploaded. */
    fun eligible(items: List<NotifItem>, prefs: NotifPrefs): List<NotifItem> {
        if (!prefs.enabled) return emptyList()
        return items.filter { it.pkg in prefs.allowedApps && (it.title.isNotBlank() || it.text.isNotBlank()) && !isSensitive(it, prefs) }.map(::redact)
    }

    /** Last defence: masks phone numbers, emails and long digit runs in what remains. */
    fun redact(n: NotifItem): NotifItem {
        fun r(s: String) = s
            .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "[email]")
            .replace(Regex("""\+?\d[\d ()-]{7,}\d"""), "[number]")
            .take(300)
        return n.copy(title = r(n.title), text = r(n.text))
    }

    private val TASK = Regex("""(?i)(\bremind|\bdue\b|deadline|\bby (today|tomorrow|tonight|\d{1,2}\s?(am|pm))|meeting (at|on)|\bat \d{1,2}(:\d{2})?\s?(am|pm)|submit|appointment|don't forget|please (send|call|reply|review|pay)|कल तक|आज तक|मीटिंग)""")

    /** On-device heuristic only. Candidates are suggestions; nothing is created until the user agrees. */
    fun extractTasks(items: List<NotifItem>, prefs: NotifPrefs): List<TaskCandidate> =
        eligible(items, prefs).filter { TASK.containsMatchIn("${it.title} ${it.text}") }
            .map { TaskCandidate("${it.title}: ${it.text}".trim(' ', ':').take(160), it.app, it) }
            .distinctBy { it.text }

    /** What the backend receives for summarizing: app, title, text, nothing else. */
    fun payload(items: List<NotifItem>): List<Map<String, String>> = items.take(40).map { mapOf("app" to it.app, "title" to it.title, "text" to it.text) }
}
