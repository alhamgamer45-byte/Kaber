package com.kabir.core

import kotlinx.serialization.json.*
import java.time.DayOfWeek
import java.time.ZonedDateTime

enum class Trigger { MANUAL, VOICE, SCHEDULE, SHORTCUT }

/** days uses ISO numbers: 1 = Monday ... 7 = Sunday. An empty set means every day. */
data class Schedule(val days: Set<Int>, val hour: Int, val minute: Int) {
    init { require(hour in 0..23 && minute in 0..59 && days.all { it in 1..7 }) }

    /** The next time this schedule fires strictly after [after]. */
    fun nextFire(after: ZonedDateTime): ZonedDateTime {
        val allowed = days.ifEmpty { (1..7).toSet() }
        var day = after.toLocalDate()
        repeat(8) {
            val candidate = day.atTime(hour, minute).atZone(after.zone)
            if (candidate.isAfter(after) && candidate.dayOfWeek.value in allowed) return candidate
            day = day.plusDays(1)
        }
        error("unreachable")
    }
}

data class Routine(
    val id: String, val name: String, val phrases: List<String>, val steps: List<Action>,
    val builtIn: Boolean = false, val icon: String = "bolt", val enabled: Boolean = true,
    val schedule: Schedule? = null, val shortcut: Boolean = false, val createdAt: Long = 0, val updatedAt: Long = 0,
)

/** One run of a routine, kept so the user can see what happened. */
data class RoutineRun(val routineId: String, val name: String, val at: Long, val trigger: Trigger, val missionId: String, val result: String = "Started")

/** Turns actions into tool JSON and back. Decoding goes through ToolValidator, so stored data can never hold an unvalidated action. */
object ActionCodec {
    fun encode(a: Action): JsonObject? {
        fun t(tool: Tool, vararg p: Pair<String, Any?>) = buildJsonObject {
            put("tool", tool.id)
            put("args", buildJsonObject { p.forEach { (k, v) -> if (v != null && v != "") put(k, if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) } })
        }
        fun r(x: Recipient) = arrayOf("contact_name" to x.name, "phone_number" to x.number)
        return when (a) {
            is Action.OpenApp -> t(Tool.OPEN_APP, "app_name" to a.name)
            is Action.SearchContact -> t(Tool.SEARCH_CONTACT, "name" to a.name)
            is Action.Dial -> t(Tool.DIAL_CONTACT, *r(a.to))
            is Action.Sms -> t(Tool.PREPARE_SMS, *r(a.to), "message" to a.message)
            is Action.WhatsApp -> t(Tool.PREPARE_WHATSAPP, *r(a.to), "message" to a.message)
            is Action.SetBrightness -> t(Tool.SET_BRIGHTNESS, "percent" to a.percent)
            is Action.AdjustBrightness -> t(Tool.ADJUST_BRIGHTNESS, "direction" to if (a.up) "up" else "down", "step" to a.step)
            is Action.SetVolume -> t(Tool.SET_VOLUME, "stream" to a.stream.name.lowercase(), "percent" to a.percent)
            is Action.AdjustVolume -> t(Tool.ADJUST_VOLUME, "stream" to a.stream.name.lowercase(), "direction" to a.direction.name.lowercase())
            is Action.Flashlight -> t(Tool.FLASHLIGHT, "state" to a.state.name.lowercase())
            is Action.OpenPanel -> t(Tool.SETTINGS_PANEL, "panel" to a.panel.name.lowercase())
            is Action.OpenScreen -> t(Tool.SYSTEM_SCREEN, "screen" to a.screen.name.lowercase())
            is Action.Alarm -> t(Tool.CREATE_ALARM, "hour" to a.hour, "minute" to a.minute, "label" to a.label)
            is Action.Timer -> t(Tool.CREATE_TIMER, "seconds" to a.seconds, "label" to a.label)
            is Action.Reminder -> t(Tool.CREATE_REMINDER, "in_minutes" to a.inMinutes, "text" to a.text)
            is Action.Event -> t(Tool.CREATE_EVENT, "title" to a.title, "start" to a.start, "duration_minutes" to a.durationMinutes, "location" to a.location)
            Action.Battery -> t(Tool.BATTERY)
            Action.DeviceInfo -> t(Tool.DEVICE_INFO)
            Action.CurrentTime -> t(Tool.CURRENT_TIME)
            is Action.Weather -> t(Tool.WEATHER, "place" to a.place)
            is Action.Research -> t(Tool.RESEARCH, "topic" to a.topic, "mode" to a.mode.name.lowercase())
            is Action.Remember -> t(Tool.REMEMBER, "key" to a.key, "value" to a.value)
            is Action.Briefing -> t(Tool.BRIEFING, "speak" to a.speak.toString())
            Action.ShowTasks -> t(Tool.SHOW_TASKS)
            is Action.SaveMemory -> t(Tool.SAVE_MEMORY, "category" to a.category.name.lowercase(), "title" to a.title, "content" to a.content)
            is Action.AgentAction -> null
        }
    }

    fun decode(step: JsonElement): Action? {
        val o = step as? JsonObject ?: return null
        val tool = (o["tool"] as? JsonPrimitive)?.contentOrNull ?: return null
        val parsed = ToolValidator.parse(tool, o["args"] as? JsonObject ?: JsonObject(emptyMap())) as? Parsed.Ok ?: return null
        return parsed.action.takeIf { it !is Action.AgentAction || it is Action.SaveMemory }
    }
}

/** Numeric and text parameters the routine editor can change without free-form typing. */
data class NumberParam(val label: String, val value: Int, val min: Int, val max: Int)

object ActionParams {
    fun number(a: Action): NumberParam? = when (a) {
        is Action.SetBrightness -> NumberParam("Brightness %", a.percent, 0, 100)
        is Action.SetVolume -> NumberParam("Volume %", a.percent, 0, 100)
        is Action.Timer -> NumberParam("Minutes", (a.seconds / 60).coerceAtLeast(1), 1, 1440)
        is Action.Reminder -> NumberParam("Minutes from start", a.inMinutes, 1, 10_080)
        else -> null
    }

    fun withNumber(a: Action, n: Int): Action? {
        val p = number(a) ?: return null
        val v = n.coerceIn(p.min, p.max)
        return when (a) {
            is Action.SetBrightness -> a.copy(percent = v)
            is Action.SetVolume -> a.copy(percent = v)
            is Action.Timer -> a.copy(seconds = v * 60)
            is Action.Reminder -> a.copy(inMinutes = v)
            else -> null
        }
    }

    fun text(a: Action): Pair<String, String>? = when (a) {
        is Action.OpenApp -> "App name" to a.name
        is Action.Reminder -> "Reminder text" to a.text
        is Action.Timer -> "Timer label" to a.label
        else -> null
    }

    fun withText(a: Action, s: String): Action? {
        val v = s.trim().take(120)
        if (v.isEmpty() && a is Action.OpenApp) return null
        return when (a) {
            is Action.OpenApp -> a.copy(name = v)
            is Action.Reminder -> if (v.isEmpty()) null else a.copy(text = v.take(200))
            is Action.Timer -> a.copy(label = v.take(80))
            else -> null
        }
    }

    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().also { it.add(to, it.removeAt(from)) }
    }
}

object Routines {
    val ICONS = listOf("bolt", "school", "bedtime", "wb_sunny", "fitness_center", "work", "home", "music_note", "star")

    /** Built-ins use only actions that need no account. Users can edit, pause or delete them. */
    fun defaults(): List<Routine> = listOf(
        Routine(
            "morning", "Morning mode", listOf("morning mode", "morning routine", "good morning mode", "सुबह मोड"),
            listOf(Action.SetBrightness(70), Action.SetVolume(VolumeStream.MEDIA, 50), Action.ShowTasks, Action.Briefing(true)), builtIn = true, icon = "wb_sunny",
        ),
        Routine(
            "night", "Night mode", listOf("night mode", "night routine", "good night mode", "sleep mode", "रात मोड"),
            listOf(Action.SetBrightness(15), Action.SetVolume(VolumeStream.MEDIA, 20), Action.Flashlight(TorchState.OFF), Action.OpenPanel(Panel.DO_NOT_DISTURB)), builtIn = true, icon = "bedtime",
        ),
        Routine(
            "study", "Study mode", listOf("study mode", "study routine", "start studying", "पढ़ाई मोड", "padhai mode"),
            listOf(Action.SetBrightness(60), Action.SetVolume(VolumeStream.MEDIA, 30), Action.Timer(25 * 60, "Study session"), Action.Reminder(25, "Study session finished. Take a break."), Action.OpenPanel(Panel.DO_NOT_DISTURB)), builtIn = true, icon = "school",
        ),
    )

    private fun norm(s: String) = ContactMatcher.normalize(s).replace(Regex("""\b(start|run|activate|enable|turn on|please|kabir|चालू|करो|कर|shuru)\b"""), "").replace(Regex("\\s+"), " ").trim()

    /** Matches a spoken phrase to an enabled routine by name or trigger phrase. Exact after tidying, so it never fires by accident. */
    fun match(text: String, routines: List<Routine>): Routine? {
        val q = norm(text)
        if (q.isEmpty()) return null
        val live = routines.filter { it.enabled }
        return live.firstOrNull { r -> (listOf(r.name) + r.phrases).any { norm(it) == q } }
            ?: live.firstOrNull { r ->
                (listOf(r.name) + r.phrases).any { norm(it).let { p -> p.length >= 5 && (q.endsWith(" $p") || q.startsWith("$p ")) && q.split(" ").size <= p.split(" ").size + 1 } }
            }
    }

    fun encodeRoutine(r: Routine): JsonObject? {
        val steps = r.steps.map { ActionCodec.encode(it) }
        if (steps.any { it == null }) return null
        return buildJsonObject {
            put("id", r.id); put("name", r.name); put("builtIn", r.builtIn); put("icon", r.icon); put("enabled", r.enabled)
            put("shortcut", r.shortcut); put("created", r.createdAt); put("updated", r.updatedAt)
            put("phrases", buildJsonArray { r.phrases.forEach { add(it) } })
            put("steps", buildJsonArray { steps.forEach { add(it!!) } })
            r.schedule?.let { s -> put("schedule", buildJsonObject { put("hour", s.hour); put("minute", s.minute); put("days", buildJsonArray { s.days.sorted().forEach { add(it) } }) }) }
        }
    }

    fun encode(list: List<Routine>): String = buildJsonArray { list.forEach { r -> encodeRoutine(r)?.let { add(it) } } }.toString()

    /** Routines with any step that no longer validates are dropped whole rather than silently changed. */
    fun decodeRoutine(el: JsonElement): Routine? {
        val o = el as? JsonObject ?: return null
        val raw = o["steps"] as? JsonArray ?: return null
        val steps = raw.map { ActionCodec.decode(it) }
        if (steps.isEmpty() || steps.size > ToolValidator.MAX_MISSION_STEPS || steps.any { it == null }) return null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val name = s("name").take(40)
        val id = s("id").take(60)
        if (name.isEmpty() || id.isEmpty()) return null
        val schedule = (o["schedule"] as? JsonObject)?.let { sc ->
            runCatching {
                Schedule(
                    (sc["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }?.toSet().orEmpty(),
                    (sc["hour"] as JsonPrimitive).int, (sc["minute"] as JsonPrimitive).int,
                )
            }.getOrNull()
        }
        return Routine(
            id, name, (o["phrases"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(40) }.orEmpty(), steps.filterNotNull(),
            (o["builtIn"] as? JsonPrimitive)?.booleanOrNull ?: false, s("icon").ifEmpty { "bolt" }.take(30),
            (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true, schedule, (o["shortcut"] as? JsonPrimitive)?.booleanOrNull ?: false,
            (o["created"] as? JsonPrimitive)?.longOrNull ?: 0L, (o["updated"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    fun decode(json: String): List<Routine> = try {
        (Json.parseToJsonElement(json) as JsonArray).mapNotNull { decodeRoutine(it) }
    } catch (e: Exception) { emptyList() }
}

/** The user's routines and their run history, persisted through [persist]. */
class RoutineBook(private val persist: Persist? = null, private val clock: () -> Long = System::currentTimeMillis) {
    private var routines: List<Routine>
    private var runs: List<RoutineRun>

    init {
        val saved = persist?.load()?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
        if (saved == null) {
            routines = Routines.defaults(); runs = emptyList()
        } else {
            routines = (saved["routines"] as? JsonArray)?.mapNotNull { Routines.decodeRoutine(it) }.orEmpty()
            runs = (saved["runs"] as? JsonArray)?.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                RoutineRun(s("routineId") ?: return@mapNotNull null, s("name").orEmpty(), s("at")?.toLongOrNull() ?: 0L,
                    Trigger.entries.firstOrNull { it.name == s("trigger") } ?: Trigger.MANUAL, s("missionId").orEmpty(), s("result").orEmpty())
            }.orEmpty()
        }
    }

    fun list() = routines
    fun enabled() = routines.filter { it.enabled }
    fun runs(routineId: String? = null) = runs.filter { routineId == null || it.routineId == routineId }.sortedByDescending { it.at }
    fun find(text: String): Routine? {
        val q = text.trim().lowercase()
        return routines.firstOrNull { it.id == q || it.name.lowercase() == q } ?: Routines.match(text, routines)
            ?: routines.filter { it.name.lowercase().contains(q) }.singleOrNull()
    }

    fun create(name: String, steps: List<Action>, phrases: List<String> = emptyList(), icon: String = "bolt"): Routine? {
        val n = name.trim().take(40)
        if (n.isEmpty() || steps.isEmpty() || routines.any { it.name.equals(n, true) }) return null
        val id = n.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "routine" } + "-" + clock() % 100000
        val r = Routine(id, n, phrases, steps.take(ToolValidator.MAX_MISSION_STEPS), icon = icon.takeIf { it in Routines.ICONS } ?: "bolt", createdAt = clock(), updatedAt = clock())
        routines = routines + r; save(); return r
    }

    fun update(id: String, f: (Routine) -> Routine): Routine? {
        val old = routines.firstOrNull { it.id == id } ?: return null
        val new = f(old).copy(id = old.id, updatedAt = clock())
        if (new.name.isBlank() || new.steps.isEmpty() || (new.name != old.name && routines.any { it.id != id && it.name.equals(new.name, true) })) return null
        routines = routines.map { if (it.id == id) new else it }; save(); return new
    }

    fun delete(id: String): Boolean { val had = routines.any { it.id == id }; routines = routines.filterNot { it.id == id }; save(); return had }
    fun restoreDefaults() { routines = routines.filterNot { it.builtIn } + Routines.defaults(); save() }

    fun record(r: Routine, trigger: Trigger, missionId: String) {
        runs = (runs + RoutineRun(r.id, r.name, clock(), trigger, missionId)).takeLast(60); save()
    }

    fun finishRun(missionId: String, result: String) {
        runs = runs.map { if (it.missionId == missionId) it.copy(result = result) else it }; save()
    }

    private fun save() {
        val json = buildJsonObject {
            put("routines", buildJsonArray { routines.forEach { r -> Routines.encodeRoutine(r)?.let { add(it) } } })
            put("runs", buildJsonArray { runs.forEach { add(buildJsonObject { put("routineId", it.routineId); put("name", it.name); put("at", it.at); put("trigger", it.trigger.name); put("missionId", it.missionId); put("result", it.result) }) } })
        }.toString()
        persist?.save?.invoke(json)
    }
}

/** Where a feature keeps its JSON. The app backs this with encrypted storage; tests use memory. */
class Persist(val load: () -> String?, val save: (String) -> Unit)
