package com.kabir.core

/** Result of a real platform call. ok=false must never be reported to the user as success. */
data class Outcome(val ok: Boolean, val message: String) {
    companion object {
        fun success(message: String) = Outcome(true, message)
        fun failure(message: String) = Outcome(false, message)
    }
}

enum class Access(val explanation: String) {
    CONTACTS("I need Contacts permission to find people. You can enable it on the Permissions screen."),
    WRITE_SETTINGS("I need 'Modify system settings' access to change brightness. Open Permissions, tap Brightness, and switch it on."),
    NOTIFICATIONS("I need Notification permission to show reminders. Enable it on the Permissions screen."),
    CALL_PHONE("Direct calling needs the Phone permission."),
}

data class InstalledApp(val label: String, val packageName: String)

interface DeviceGateway {
    fun has(access: Access): Boolean
    /** Shows the system prompt or settings page for this access. */
    fun request(access: Access)

    fun launchableApps(): List<InstalledApp>
    fun launch(app: InstalledApp): Outcome
    fun brightnessPercent(): Int?
    fun setBrightness(percent: Int): Outcome
    fun setVolume(stream: VolumeStream, percent: Int): Outcome
    fun adjustVolume(stream: VolumeStream, direction: Direction): Outcome
    fun flashlight(state: TorchState): Outcome
    fun openPanel(panel: Panel): Outcome
    fun openScreen(screen: Screen): Outcome
    fun setAlarm(hour: Int, minute: Int, label: String): Outcome
    fun setTimer(seconds: Int, label: String): Outcome
    fun scheduleReminder(inMinutes: Int, text: String): Outcome
    fun createEvent(title: String, start: String, durationMinutes: Int, location: String): Outcome
    fun battery(): Outcome
    fun deviceInfo(): Outcome
    fun currentTime(): Outcome
    /** Implementations must do this off the main thread. */
    suspend fun findContacts(query: String): List<Contact>
    fun openDialer(number: String): Outcome
    fun callDirectly(number: String): Outcome
    fun openSms(number: String, message: String): Outcome
    fun openWhatsApp(internationalDigits: String, message: String): Outcome
}

/** Network-backed information, kept separate from device control. */
interface InfoGateway {
    suspend fun weather(place: String): Outcome
    /** Shows the full report in the UI and returns a short overview. */
    suspend fun research(topic: String, mode: ResearchMode): Outcome
    /** Shows today's briefing in the UI (and speaks it if asked). Must use real data or fail. */
    suspend fun briefing(speak: Boolean): Outcome = Outcome.failure("The daily briefing isn't available.")
}

interface UserPrompter {
    suspend fun confirm(title: String, detail: String): Boolean
    /** Returns the chosen index, or null if cancelled. */
    suspend fun choose(title: String, options: List<String>): Int?
    /** Android's own contact picker, which needs no Contacts permission. */
    suspend fun pickContact(): Contact?
}

interface MemoryPort {
    val enabled: Boolean
    fun nickname(name: String): String?
    fun save(key: String, value: String): Outcome
    /** Saved ongoing tasks, for "show my pending tasks". */
    fun tasks(): List<String> = emptyList()
}

data class ActionSettings(val directCall: Boolean = false, val countryCode: String = "91")
