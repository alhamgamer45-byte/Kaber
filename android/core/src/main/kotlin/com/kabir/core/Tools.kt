package com.kabir.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The only actions the AI (or the offline parser) can ever request. */
enum class Tool(val id: String) {
    OPEN_APP("open_app"),
    SEARCH_CONTACT("search_contact"),
    DIAL_CONTACT("dial_contact"),
    PREPARE_SMS("prepare_sms"),
    PREPARE_WHATSAPP("prepare_whatsapp_message"),
    SET_BRIGHTNESS("set_brightness"),
    ADJUST_BRIGHTNESS("adjust_brightness"),
    SET_VOLUME("set_volume"),
    ADJUST_VOLUME("adjust_volume"),
    FLASHLIGHT("toggle_flashlight"),
    SETTINGS_PANEL("open_settings_panel"),
    SYSTEM_SCREEN("open_system_screen"),
    CREATE_ALARM("create_alarm"),
    CREATE_TIMER("create_timer"),
    CREATE_REMINDER("create_reminder"),
    CREATE_EVENT("create_calendar_event"),
    BATTERY("get_battery_status"),
    DEVICE_INFO("get_device_info"),
    CURRENT_TIME("get_current_time"),
    WEATHER("get_weather"),
    RESEARCH("start_web_research"),
    REMEMBER("remember"),
    CREATE_MISSION("create_mission"),
    GET_MISSION_STATUS("get_mission_status"),
    PAUSE_MISSION("pause_mission"),
    RESUME_MISSION("resume_mission"),
    CANCEL_MISSION("cancel_mission"),
    RETRY_MISSION_STEP("retry_mission_step"),
    SAVE_MEMORY("save_memory"),
    SEARCH_MEMORY("search_memory"),
    UPDATE_MEMORY("update_memory"),
    DELETE_MEMORY("delete_memory"),
    LIST_MEMORIES("list_memories"),
    CREATE_ROUTINE("create_routine"),
    EDIT_ROUTINE("edit_routine"),
    RUN_ROUTINE("run_routine"),
    PAUSE_ROUTINE("pause_routine"),
    DELETE_ROUTINE("delete_routine"),
    LIST_ROUTINES("list_routines"),
    BRIEFING("get_daily_briefing"),
    SHOW_TASKS("show_pending_tasks");

    companion object {
        private val ALSO = mapOf("plan_mission" to CREATE_MISSION, "prepare_call" to DIAL_CONTACT, "prepare_whatsapp" to PREPARE_WHATSAPP, "start_research" to RESEARCH)

        fun byId(id: String): Tool? = entries.firstOrNull { it.id == id } ?: ALSO[id]
    }
}

enum class VolumeStream { MEDIA, RING, NOTIFICATION, ALARM }
enum class Direction { UP, DOWN, MUTE, UNMUTE }
enum class TorchState { ON, OFF, TOGGLE }
enum class Panel { WIFI, BLUETOOTH, INTERNET, NFC, VOLUME, BATTERY, DISPLAY, LOCATION, DO_NOT_DISTURB, NOTIFICATIONS, SETTINGS }
enum class Screen { CAMERA, GALLERY, DIALER }
enum class ResearchMode { QUICK, STANDARD, DEEP }
enum class MissionOp { STATUS, PAUSE, RESUME, CANCEL, RETRY }

/** A recipient is either a contact name or a number the user dictated. */
data class Recipient(val name: String?, val number: String?)

sealed interface Action {
    data class OpenApp(val name: String) : Action
    data class SearchContact(val name: String) : Action
    data class Dial(val to: Recipient) : Action
    data class Sms(val to: Recipient, val message: String) : Action
    data class WhatsApp(val to: Recipient, val message: String) : Action
    data class SetBrightness(val percent: Int) : Action
    data class AdjustBrightness(val up: Boolean, val step: Int) : Action
    data class SetVolume(val stream: VolumeStream, val percent: Int) : Action
    data class AdjustVolume(val stream: VolumeStream, val direction: Direction) : Action
    data class Flashlight(val state: TorchState) : Action
    data class OpenPanel(val panel: Panel) : Action
    data class OpenScreen(val screen: Screen) : Action
    data class Alarm(val hour: Int, val minute: Int, val label: String) : Action
    data class Timer(val seconds: Int, val label: String) : Action
    data class Reminder(val inMinutes: Int, val text: String) : Action
    data class Event(val title: String, val start: String, val durationMinutes: Int, val location: String) : Action
    data object Battery : Action
    data object DeviceInfo : Action
    data object CurrentTime : Action
    data class Weather(val place: String) : Action
    data class Research(val topic: String, val mode: ResearchMode) : Action
    data class Remember(val key: String, val value: String) : Action
    data class Briefing(val speak: Boolean) : Action
    data object ShowTasks : Action

    /** Handled by AgentTools (missions, memory, routines), never by the single-action pipeline. */
    sealed interface AgentAction : Action
    data class Mission(val title: String, val steps: List<Action>, val request: String = "") : AgentAction
    data class MissionControl(val op: MissionOp) : AgentAction
    data class RunRoutine(val name: String) : AgentAction
    data class SaveMemory(val category: MemoryCategory, val title: String, val content: String) : AgentAction
    data class SearchMemory(val query: String) : AgentAction
    data class UpdateMemory(val title: String, val content: String) : AgentAction
    data class DeleteMemory(val title: String) : AgentAction
    data class ListMemories(val category: MemoryCategory?) : AgentAction
    data class CreateRoutine(val name: String, val steps: List<Action>, val phrases: List<String>, val icon: String) : AgentAction
    data class EditRoutine(val name: String, val newName: String?, val steps: List<Action>?, val phrases: List<String>?) : AgentAction
    data class PauseRoutine(val name: String, val paused: Boolean) : AgentAction
    data class DeleteRoutine(val name: String) : AgentAction
    data object ListRoutines : AgentAction
}

sealed interface Parsed {
    data class Ok(val action: Action) : Parsed
    data class Invalid(val reason: String) : Parsed
}

private class Bad(message: String) : Exception(message)

/** Validates untrusted tool arguments. Nothing reaches Android without passing here. */
object ToolValidator {
    fun parse(toolName: String, args: JsonObject): Parsed {
        val tool = Tool.byId(toolName) ?: return Parsed.Invalid("Unsupported tool: ${toolName.take(60)}")
        return try {
            Parsed.Ok(build(tool, args))
        } catch (e: Bad) {
            Parsed.Invalid(e.message ?: "Invalid arguments")
        }
    }

    private fun build(tool: Tool, a: JsonObject): Action = when (tool) {
        Tool.OPEN_APP -> Action.OpenApp(a.text("app_name", 60))
        Tool.SEARCH_CONTACT -> Action.SearchContact(a.text("name", 80))
        Tool.DIAL_CONTACT -> Action.Dial(a.recipient())
        Tool.PREPARE_SMS -> Action.Sms(a.recipient(), a.text("message", 1000))
        Tool.PREPARE_WHATSAPP -> Action.WhatsApp(a.recipient(), a.text("message", 2000))
        Tool.SET_BRIGHTNESS -> Action.SetBrightness(a.int("percent", 0, 100))
        Tool.ADJUST_BRIGHTNESS -> Action.AdjustBrightness(
            a.choice("direction", listOf("up", "down")) == "up",
            a.intOr("step", 20, 1, 100),
        )
        Tool.SET_VOLUME -> Action.SetVolume(a.enumOr("stream", VolumeStream.MEDIA), a.int("percent", 0, 100))
        Tool.ADJUST_VOLUME -> Action.AdjustVolume(a.enumOr("stream", VolumeStream.MEDIA), a.enum<Direction>("direction"))
        Tool.FLASHLIGHT -> Action.Flashlight(a.enum<TorchState>("state"))
        Tool.SETTINGS_PANEL -> Action.OpenPanel(a.enum<Panel>("panel"))
        Tool.SYSTEM_SCREEN -> Action.OpenScreen(a.enum<Screen>("screen"))
        Tool.CREATE_ALARM -> Action.Alarm(a.int("hour", 0, 23), a.int("minute", 0, 59), a.optional("label", 80))
        Tool.CREATE_TIMER -> Action.Timer(a.int("seconds", 1, 86_400), a.optional("label", 80))
        Tool.CREATE_REMINDER -> Action.Reminder(a.int("in_minutes", 1, 525_600), a.text("text", 200))
        Tool.CREATE_EVENT -> {
            val start = a.text("start", 25)
            if (!Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?""").matches(start)) {
                throw Bad("start must look like 2026-01-31T18:30")
            }
            Action.Event(a.text("title", 120), start, a.intOr("duration_minutes", 60, 5, 1440), a.optional("location", 120))
        }
        Tool.BATTERY -> Action.Battery
        Tool.DEVICE_INFO -> Action.DeviceInfo
        Tool.CURRENT_TIME -> Action.CurrentTime
        Tool.WEATHER -> Action.Weather(a.text("place", 80))
        Tool.RESEARCH -> Action.Research(a.text("topic", 300), a.enumOr("mode", ResearchMode.STANDARD))
        Tool.REMEMBER -> Action.Remember(a.text("key", 60), a.text("value", 200))
        Tool.CREATE_MISSION -> Action.Mission(
            a.optional("name", 80).ifEmpty { a.text("title", 80) },
            steps(a, 2, MAX_MISSION_STEPS),
            a.optional("request", 500),
        )
        Tool.GET_MISSION_STATUS -> Action.MissionControl(MissionOp.STATUS)
        Tool.PAUSE_MISSION -> Action.MissionControl(MissionOp.PAUSE)
        Tool.RESUME_MISSION -> Action.MissionControl(MissionOp.RESUME)
        Tool.CANCEL_MISSION -> Action.MissionControl(MissionOp.CANCEL)
        Tool.RETRY_MISSION_STEP -> Action.MissionControl(MissionOp.RETRY)
        Tool.SAVE_MEMORY -> Action.SaveMemory(a.category("category") ?: throw Bad("category is required"), a.text("title", 60), a.text("content", 200))
        Tool.SEARCH_MEMORY -> Action.SearchMemory(a.text("query", 100))
        Tool.UPDATE_MEMORY -> Action.UpdateMemory(a.text("title", 60), a.text("content", 200))
        Tool.DELETE_MEMORY -> Action.DeleteMemory(a.text("title", 60))
        Tool.LIST_MEMORIES -> Action.ListMemories(a.category("category"))
        Tool.CREATE_ROUTINE -> Action.CreateRoutine(a.text("name", 40), steps(a, 1, MAX_MISSION_STEPS), a.strings("phrases"), a.optional("icon", 30))
        Tool.EDIT_ROUTINE -> Action.EditRoutine(
            a.text("name", 40), a.optional("new_name", 40).ifEmpty { null },
            if (a["steps"] == null) null else steps(a, 1, MAX_MISSION_STEPS),
            if (a["phrases"] == null) null else a.strings("phrases"),
        )
        Tool.RUN_ROUTINE -> Action.RunRoutine(a.text("name", 60))
        Tool.PAUSE_ROUTINE -> Action.PauseRoutine(a.text("name", 40), a.raw("paused")?.lowercase() != "false")
        Tool.DELETE_ROUTINE -> Action.DeleteRoutine(a.text("name", 40))
        Tool.LIST_ROUTINES -> Action.ListRoutines
        Tool.BRIEFING -> Action.Briefing(a.raw("speak")?.lowercase() == "true")
        Tool.SHOW_TASKS -> Action.ShowTasks
    }

    /** Steps are validated one by one. Plans, routines and other agent-level actions cannot be nested inside a plan. */
    private fun steps(a: JsonObject, min: Int, max: Int): List<Action> {
        val list = (a["steps"] as? kotlinx.serialization.json.JsonArray) ?: throw Bad("steps must be a list")
        if (list.size < min || list.size > max) throw Bad("steps must have $min to $max items")
        return list.mapIndexed { i, el ->
            val o = el as? JsonObject ?: throw Bad("step ${i + 1} is not an object")
            val name = o.text("tool", 40)
            when (val p = parse(name, o["args"] as? JsonObject ?: JsonObject(emptyMap()))) {
                is Parsed.Ok -> if (p.action is Action.AgentAction && p.action !is Action.SaveMemory) throw Bad("step ${i + 1}: that tool cannot be used inside a plan")
                else p.action
                is Parsed.Invalid -> throw Bad("step ${i + 1}: ${p.reason}")
            }
        }
    }

    private fun JsonObject.category(key: String): MemoryCategory? {
        val v = raw(key)?.takeIf { it.isNotEmpty() } ?: return null
        return MemoryCategory.parse(v) ?: throw Bad("$key must be one of ${MemoryCategory.entries.map { it.name.lowercase() }}")
    }

    private fun JsonObject.strings(key: String): List<String> {
        val arr = this[key] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        if (arr.size > 8) throw Bad("$key has too many items")
        return arr.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.take(40)?.ifEmpty { null } }
    }

    const val MAX_MISSION_STEPS = 8

    private fun JsonObject.raw(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.content != "null" || it.isString }?.content?.trim()

    private fun JsonObject.optional(key: String, max: Int): String {
        val v = raw(key).orEmpty()
        if (v.length > max) throw Bad("$key is too long")
        return v
    }

    private fun JsonObject.text(key: String, max: Int): String =
        optional(key, max).ifEmpty { throw Bad("$key is required") }

    private fun JsonObject.int(key: String, min: Int, max: Int): Int {
        val n = raw(key)?.toDoubleOrNull() ?: throw Bad("$key must be a number")
        if (n != Math.floor(n) || n < min || n > max) throw Bad("$key must be a whole number from $min to $max")
        return n.toInt()
    }

    private fun JsonObject.intOr(key: String, default: Int, min: Int, max: Int) =
        if (raw(key) == null) default else int(key, min, max)

    private fun JsonObject.choice(key: String, allowed: List<String>): String {
        val v = raw(key)?.lowercase()
        if (v == null || v !in allowed) throw Bad("$key must be one of $allowed")
        return v
    }

    private inline fun <reified E : Enum<E>> JsonObject.enum(key: String): E {
        val v = raw(key)?.lowercase()
        return enumValues<E>().firstOrNull { it.name.lowercase() == v }
            ?: throw Bad("$key must be one of ${enumValues<E>().map { it.name.lowercase() }}")
    }

    private inline fun <reified E : Enum<E>> JsonObject.enumOr(key: String, default: E): E =
        if (raw(key) == null) default else enum<E>(key)

    private fun JsonObject.recipient(): Recipient {
        val name = optional("contact_name", 80).ifEmpty { null }
        val number = optional("phone_number", 20).ifEmpty { null }
        if (name == null && number == null) throw Bad("contact_name or phone_number is required")
        if (number != null && !Regex("""\+?[0-9 ()-]{3,20}""").matches(number)) throw Bad("phone_number is not valid")
        return Recipient(name, number)
    }
}
