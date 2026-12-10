package com.kabir.core

import kotlinx.coroutines.CoroutineScope

/**
 * The single place where missions, memory and routines are controlled, by the AI, by voice or by the UI.
 * Every result is a real Outcome: nothing reports success unless the thing actually happened.
 */
class AgentTools(
    private val pipeline: ActionPipeline,
    device: DeviceGateway,
    private val user: UserPrompter,
    val memory: MemoryBook,
    private val memoryEnabled: () -> Boolean,
    val routines: RoutineBook,
    scope: CoroutineScope,
    missionStore: Persist? = null,
    clock: () -> Long = System::currentTimeMillis,
    private val onMissionFinished: (Mission) -> Unit = {},
) {
    val runner = MissionRunner(device, user, scope, { executeStep(it) }, missionStore, clock) { m ->
        if (m.routineId != null) routines.finishRun(m.id, "${m.state.name.lowercase()} (${m.done}/${m.steps.size} steps)")
        onMissionFinished(m)
    }

    fun matchRoutine(text: String): Routine? = Routines.match(text, routines.list())

    /** Entry point for AI tool calls and offline commands. Single phone actions fall through to the pipeline. */
    suspend fun execute(a: Action): Outcome = when (a) {
        is Action.Mission -> startMission(a)
        is Action.MissionControl -> control(a.op)
        is Action.RunRoutine -> routines.find(a.name)?.let { runRoutine(it, Trigger.VOICE) }
            ?: Outcome.failure("There is no routine called '${a.name}'. Your routines: ${routines.list().joinToString { it.name }.ifEmpty { "none" }}.")
        is Action.SaveMemory -> saveMemory(a, ask = true)
        is Action.SearchMemory -> searchMemory(a.query)
        is Action.UpdateMemory -> updateMemory(a)
        is Action.DeleteMemory -> deleteMemory(a)
        is Action.ListMemories -> listMemories(a.category)
        is Action.CreateRoutine -> createRoutine(a)
        is Action.EditRoutine -> editRoutine(a)
        is Action.PauseRoutine -> pauseRoutine(a)
        is Action.DeleteRoutine -> deleteRoutine(a)
        Action.ListRoutines -> listRoutines()
        else -> pipeline.run(a)
    }

    /** Steps inside a mission or routine: the mission approval already covered them, so memory saves don't ask twice. */
    private suspend fun executeStep(a: Action): Outcome = when (a) {
        is Action.SaveMemory -> saveMemory(a, ask = false)
        is Action.AgentAction -> Outcome.failure("That cannot run as a step.")
        else -> pipeline.run(a)
    }

    // ---- missions ----

    private fun startMission(a: Action.Mission): Outcome {
        val m = runner.start(a.title, a.request, a.steps) ?: return Outcome.failure("Another mission is still running. Pause or cancel it first.")
        return Outcome.success("Started mission '${m.name}' with ${m.steps.size} steps. It runs in the background and progress is on the Missions screen. I haven't completed anything yet; the real result will be reported when it ends.")
    }

    fun runRoutine(r: Routine, trigger: Trigger): Outcome {
        if (!r.enabled) return Outcome.failure("The routine '${r.name}' is paused. Enable it first.")
        val m = runner.start(r.name, "Routine: ${r.name}", r.steps, r.id) ?: return Outcome.failure("Another mission is still running. Pause or cancel it first.")
        routines.record(r, trigger, m.id)
        // A very short routine can end before it is recorded; close the run so history never stays "Started".
        runner.get(m.id)?.takeIf { it.state.terminal }?.let { routines.finishRun(it.id, "${it.state.name.lowercase()} (${it.done}/${it.steps.size} steps)") }
        return Outcome.success("Started routine '${r.name}' (${r.steps.size} steps). It runs in the background; I haven't completed anything yet.")
    }

    private fun control(op: MissionOp): Outcome {
        val cur = runner.current.value
        return when (op) {
            MissionOp.STATUS -> (cur ?: runner.history.value.firstOrNull())?.let { Outcome.success(it.summary()) } ?: Outcome.success("There are no missions yet.")
            MissionOp.PAUSE -> if (runner.active && cur?.state != MissionState.PAUSED) { runner.pause(); Outcome.success("Pausing after the current step.") } else Outcome.failure("No mission is running.")
            MissionOp.RESUME -> if (cur?.state == MissionState.PAUSED || (runner.active && cur?.state == MissionState.RUNNING)) { runner.resume(); Outcome.success("Resuming.") } else Outcome.failure("No mission is paused.")
            MissionOp.CANCEL -> if (runner.active) { runner.cancel(); Outcome.success("Cancelling. Steps already done stay done.") } else Outcome.failure("No mission is running.")
            MissionOp.RETRY -> if (runner.active) Outcome.failure("A mission is still running.")
            else runner.continueMission()?.let { Outcome.success("Retrying '${it.name}': unfinished steps will run again.") } ?: Outcome.failure("There is no failed or cancelled mission to continue.")
        }
    }

    // ---- memory ----

    private fun memoryOff() = if (memoryEnabled()) null else Outcome.failure("Memory is turned off. You can enable it in the Memory screen.")

    private suspend fun saveMemory(a: Action.SaveMemory, ask: Boolean): Outcome {
        memoryOff()?.let { return it }
        if (MemoryPolicy.isSensitive(a.title, a.content)) return Outcome.failure("I don't store passwords, OTPs, card, bank or ID numbers.")
        if (ask && !user.confirm("Remember this?", "${a.category.label}\n${a.title}: ${a.content}")) return Outcome.failure("Cancelled. Nothing was saved.")
        return when (val r = memory.add(a.category, a.title, a.content, approved = true)) {
            is Proposal.Added -> Outcome.success("Saved to memory: ${a.title}.")
            is Proposal.Refused -> Outcome.failure(r.reason)
        }
    }

    private fun searchMemory(q: String): Outcome {
        memoryOff()?.let { return it }
        val hits = memory.search(q).filter { it.approved }
        return if (hits.isEmpty()) Outcome.success("Nothing saved matches '$q'.") else Outcome.success(hits.take(10).joinToString("\n") { "${it.title} (${it.category.label}): ${it.content}" })
    }

    private fun listMemories(c: MemoryCategory?): Outcome {
        memoryOff()?.let { return it }
        val items = memory.all().filter { c == null || it.category == c }
        return if (items.isEmpty()) Outcome.success("No memories saved${c?.let { " in ${it.label.lowercase()}" } ?: ""}.")
        else Outcome.success(items.take(30).joinToString("\n") { "${it.title} (${it.category.label}): ${it.content}${if (it.approved) "" else " [not approved yet]"}" })
    }

    private suspend fun resolveMemory(title: String): Pair<MemoryItem?, Outcome?> {
        val found = memory.find(title)
        return when {
            found.isEmpty() -> null to Outcome.failure("I couldn't find a memory called '$title'.")
            found.size == 1 -> found[0] to null
            else -> {
                val i = user.choose("Which memory?", found.map { "${it.title}: ${it.content}" })
                if (i == null) null to Outcome.failure("Cancelled. Nothing was changed.") else found[i] to null
            }
        }
    }

    private suspend fun updateMemory(a: Action.UpdateMemory): Outcome {
        memoryOff()?.let { return it }
        val (item, err) = resolveMemory(a.title)
        if (item == null) return err!!
        if (MemoryPolicy.isSensitive(item.title, a.content)) return Outcome.failure("I don't store passwords, OTPs, card, bank or ID numbers.")
        if (!user.confirm("Update this memory?", "${item.title}\nFrom: ${item.content}\nTo: ${a.content}")) return Outcome.failure("Cancelled. Nothing was changed.")
        return when (val r = memory.update(item.id, content = a.content)) {
            is Proposal.Added -> Outcome.success("Updated '${item.title}'.")
            is Proposal.Refused -> Outcome.failure(r.reason)
        }
    }

    private suspend fun deleteMemory(a: Action.DeleteMemory): Outcome {
        memoryOff()?.let { return it }
        val (item, err) = resolveMemory(a.title)
        if (item == null) return err!!
        if (!user.confirm("Delete this memory?", "${item.title}: ${item.content}")) return Outcome.failure("Cancelled. Nothing was deleted.")
        return if (memory.delete(item.id)) Outcome.success("Deleted '${item.title}'.") else Outcome.failure("That memory was already gone.")
    }

    // ---- routines ----

    private fun listRoutines(): Outcome =
        if (routines.list().isEmpty()) Outcome.success("You have no routines.")
        else Outcome.success(routines.list().joinToString("\n") { "${it.name}${if (it.enabled) "" else " (paused)"}: ${it.steps.joinToString(", ") { s -> ActionText.describe(s) }}" })

    private suspend fun createRoutine(a: Action.CreateRoutine): Outcome {
        if (routines.list().any { it.name.equals(a.name, true) }) return Outcome.failure("A routine called '${a.name}' already exists. Use edit instead.")
        val list = a.steps.mapIndexed { i, s -> "${i + 1}. ${ActionText.describe(s)}" }.joinToString("\n")
        if (!user.confirm("Create routine '${a.name}'?", list)) return Outcome.failure("Cancelled. No routine was created.")
        val r = routines.create(a.name, a.steps, a.phrases, a.icon) ?: return Outcome.failure("I couldn't create that routine.")
        return Outcome.success("Created routine '${r.name}' with ${r.steps.size} steps. Say its name to run it.")
    }

    private suspend fun editRoutine(a: Action.EditRoutine): Outcome {
        val r = routines.find(a.name) ?: return Outcome.failure("There is no routine called '${a.name}'.")
        val change = buildString {
            a.newName?.let { append("Rename to $it\n") }
            a.steps?.let { append("New steps:\n" + it.mapIndexed { i, s -> "${i + 1}. ${ActionText.describe(s)}" }.joinToString("\n")) }
            a.phrases?.let { append("\nVoice phrases: ${it.joinToString()}") }
        }.trim()
        if (change.isEmpty()) return Outcome.failure("Nothing to change.")
        if (!user.confirm("Edit routine '${r.name}'?", change)) return Outcome.failure("Cancelled. The routine is unchanged.")
        val new = routines.update(r.id) { it.copy(name = a.newName ?: it.name, steps = a.steps ?: it.steps, phrases = a.phrases ?: it.phrases) }
            ?: return Outcome.failure("I couldn't save that change. The name may already be used.")
        return Outcome.success("Updated routine '${new.name}'.")
    }

    private fun pauseRoutine(a: Action.PauseRoutine): Outcome {
        val r = routines.find(a.name) ?: return Outcome.failure("There is no routine called '${a.name}'.")
        routines.update(r.id) { it.copy(enabled = !a.paused) }
        return Outcome.success("Routine '${r.name}' is ${if (a.paused) "paused. It won't run by voice or on schedule" else "enabled"}.")
    }

    private suspend fun deleteRoutine(a: Action.DeleteRoutine): Outcome {
        val r = routines.find(a.name) ?: return Outcome.failure("There is no routine called '${a.name}'.")
        if (!user.confirm("Delete routine '${r.name}'?", "This cannot be undone.")) return Outcome.failure("Cancelled. Nothing was deleted.")
        return if (routines.delete(r.id)) Outcome.success("Deleted routine '${r.name}'.") else Outcome.failure("That routine was already gone.")
    }
}
