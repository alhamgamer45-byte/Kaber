package com.kabir.core

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AgentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val device = FakeDevice()
    private val user = FakeUser()
    private var memoryOn = true
    private val port = object : MemoryPort {
        override val enabled get() = memoryOn
        override fun nickname(name: String): String? = null
        override fun save(key: String, value: String) = Outcome.success("saved")
    }
    private val info = object : InfoGateway {
        override suspend fun weather(place: String) = Outcome.success("sunny")
        override suspend fun research(topic: String, mode: ResearchMode) = Outcome.success("report")
    }
    private val pipeline = ActionPipeline(device, info, user, port) { ActionSettings() }
    private var missionJson: String? = null
    private val book = MemoryBook()
    private val routines = RoutineBook()
    private var finished: Mission? = null

    private fun tools(u: UserPrompter = user, store: Persist? = Persist({ missionJson }, { missionJson = it })) =
        AgentTools(pipeline, device, u, book, { memoryOn }, routines, scope, store) { finished = it }

    @After fun stop() { scope.cancel() }

    private fun <T> until(what: String, f: () -> T?): T = runBlocking {
        withTimeout(5000) { while (true) { f()?.let { return@withTimeout it }; delay(10) }; error("unreachable") }
    }
    private fun AgentTools.waitEnd(): Mission = until("mission end") { runner.current.value?.takeIf { it.state.terminal } }
    private fun run(t: AgentTools, a: Action) = runBlocking { t.execute(a) }
    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    private val plan = listOf(Action.SetBrightness(40), Action.SetVolume(VolumeStream.MEDIA, 30), Action.Timer(600, "study"))

    // 1 create a multi-step mission
    @Test fun missionRunsStepsAndReportsRealResult() {
        val t = tools()
        val out = run(t, Action.Mission("Study", plan, "study plan"))
        assertTrue(out.message, out.ok)
        assertFalse("must not claim completion at start", out.message.contains("completed", true) && !out.message.contains("haven't"))
        val m = t.waitEnd()
        assertEquals(MissionState.COMPLETED, m.state)
        assertTrue(m.steps.all { it.state == StepState.DONE })
        assertEquals(40, device.level)
        assertTrue(device.log.contains("timer 600"))
        assertEquals(1.0f, m.progress, 0.001f)
        assertTrue(m.steps.first().startedAt != null && m.steps.first().finishedAt != null)
    }

    // 2 pause and resume
    @Test fun pauseAndResume() {
        val gate = CompletableDeferred<Unit>()
        val slow = object : DeviceGateway by device {
            override fun setBrightness(percent: Int): Outcome { device.setBrightness(percent); return Outcome.success("ok") }
            override fun setVolume(stream: VolumeStream, percent: Int): Outcome { runBlocking { gate.await() }; return device.setVolume(stream, percent) }
        }
        val p = ActionPipeline(slow, info, user, port) { ActionSettings() }
        val t = AgentTools(p, slow, user, book, { true }, routines, scope)
        run(t, Action.Mission("Pausable", plan, "x"))
        until("running") { t.runner.current.value?.takeIf { it.steps[0].state == StepState.DONE } }
        run(t, Action.MissionControl(MissionOp.PAUSE))
        gate.complete(Unit)
        until("paused") { t.runner.current.value?.takeIf { it.state == MissionState.PAUSED } }
        assertNotEquals(StepState.DONE, t.runner.current.value!!.steps[2].state)
        assertTrue(run(t, Action.MissionControl(MissionOp.RESUME)).ok)
        assertEquals(MissionState.COMPLETED, t.waitEnd().state)
    }

    // 3 cancel
    @Test fun cancelStopsRemainingSteps() {
        val t = tools()
        val gate = CompletableDeferred<Unit>()
        val slow = object : DeviceGateway by device {
            override fun setVolume(stream: VolumeStream, percent: Int): Outcome { runBlocking { gate.await() }; return device.setVolume(stream, percent) }
        }
        val p = ActionPipeline(slow, info, user, port) { ActionSettings() }
        val t2 = AgentTools(p, slow, user, book, { true }, routines, scope)
        run(t2, Action.Mission("C", plan, "x"))
        until("step2") { t2.runner.current.value?.takeIf { it.steps[1].state == StepState.RUNNING } }
        assertTrue(run(t2, Action.MissionControl(MissionOp.CANCEL)).ok)
        gate.complete(Unit)
        val m = t2.waitEnd()
        assertEquals(MissionState.CANCELLED, m.state)
        assertFalse(device.log.contains("timer 600"))
        assertEquals(StepState.SKIPPED, m.steps[2].state)
        assertFalse(run(t, Action.MissionControl(MissionOp.CANCEL)).ok)
    }

    // 4 recover after reopening the app
    @Test fun missionsSurviveRestartAndInterruptedOnesAreMarkedHonestly() {
        val t = tools()
        run(t, Action.Mission("Saved", plan, "x"))
        t.waitEnd()
        val reopened = tools()
        assertEquals(MissionState.COMPLETED, reopened.runner.history.value.first().state)
        // simulate a kill mid-run
        val m = reopened.runner.history.value.first()
        val killed = MissionCodec.encode(listOf(m.copy(state = MissionState.RUNNING, steps = m.steps.mapIndexed { i, s -> if (i == 2) s.copy(state = StepState.RUNNING) else s })))
        val again = tools(store = Persist({ killed }, { }))
        val loaded = again.runner.history.value.first()
        assertEquals(MissionState.CANCELLED, loaded.state)
        assertTrue(loaded.events.last().text.contains("Interrupted"))
    }

    // 5 failed action, then retry
    @Test fun failedStepStopsMissionAndRetryRunsOnlyUnfinishedSteps() {
        device.granted.remove(Access.WRITE_SETTINGS)
        val t = tools()
        run(t, Action.Mission("F", plan, "x"))
        val m = t.waitEnd()
        assertEquals(MissionState.FAILED, m.state)
        assertEquals(StepState.FAILED, m.steps[0].state)
        assertTrue(m.steps[0].error.isNotBlank())
        assertEquals(StepState.SKIPPED, m.steps[1].state)
        assertFalse(device.log.any { it.startsWith("timer") })
        device.granted.add(Access.WRITE_SETTINGS)
        assertTrue(run(t, Action.MissionControl(MissionOp.RETRY)).ok)
        val done = until("retry done") { t.runner.current.value?.takeIf { it.state == MissionState.COMPLETED } }
        assertTrue(done.steps.all { it.state == StepState.DONE })
    }

    // 6 + 7 save explicit memory, retrieve only relevant
    @Test fun savesOnlyWithConfirmationAndRetrievesOnlyRelevant() {
        val t = tools()
        user.yes = false
        assertFalse(run(t, Action.SaveMemory(MemoryCategory.NOTE, "Chemistry exam", "Chemistry exam on 12 January")).ok)
        assertTrue(book.all().isEmpty())
        user.yes = true
        assertTrue(run(t, Action.SaveMemory(MemoryCategory.NOTE, "Chemistry exam", "Chemistry exam on 12 January")).ok)
        run(t, Action.SaveMemory(MemoryCategory.NOTE, "Gym", "Gym every Monday at 6"))
        run(t, Action.SaveMemory(MemoryCategory.LANGUAGE, "Language", "Reply in Hinglish"))
        val rel = book.relevant("when is my chemistry exam")
        assertTrue(rel.any { it.contains("Chemistry") })
        assertFalse(rel.any { it.contains("Gym") })
        assertTrue("language preference always sent", rel.any { it.contains("Hinglish") })
        assertTrue(run(t, Action.SearchMemory("chemistry")).message.contains("12 January"))
    }

    // 8 edit, 9 delete
    @Test fun editAndDeleteNeedConfirmation() {
        val t = tools()
        run(t, Action.SaveMemory(MemoryCategory.NOTE, "Exam", "Exam on Monday"))
        user.yes = false
        assertFalse(run(t, Action.UpdateMemory("Exam", "Exam on Friday")).ok)
        assertEquals("Exam on Monday", book.all().single().content)
        user.yes = true
        assertTrue(run(t, Action.UpdateMemory("Exam", "Exam on Friday")).ok)
        assertEquals("Exam on Friday", book.all().single().content)
        assertTrue(book.all().single().updatedAt >= book.all().single().createdAt)
        user.yes = false
        assertFalse(run(t, Action.DeleteMemory("Exam")).ok)
        assertEquals(1, book.all().size)
        user.yes = true
        assertTrue(run(t, Action.DeleteMemory("Exam")).ok)
        assertTrue(book.all().isEmpty())
        assertFalse(run(t, Action.DeleteMemory("Exam")).ok)
    }

    // 10 disable memory
    @Test fun disabledMemoryRefusesEverything() {
        val t = tools()
        memoryOn = false
        assertFalse(run(t, Action.SaveMemory(MemoryCategory.NOTE, "A", "something")).ok)
        assertFalse(run(t, Action.SearchMemory("something")).ok)
        assertFalse(run(t, Action.ListMemories(null)).ok)
        assertTrue(book.all().isEmpty())
    }

    @Test fun sensitiveDataIsNeverStored() {
        val t = tools()
        listOf("my password is hunter2", "bank otp 482913", "card 4111 1111 1111 1111").forEach {
            assertFalse(it, run(t, Action.SaveMemory(MemoryCategory.NOTE, "Secret", it)).ok)
        }
        assertTrue(book.all().isEmpty())
        assertTrue(book.add(MemoryCategory.NOTE, "x", "password is abc123", true) is Proposal.Refused)
    }

    @Test fun memoryExportCategoriesAndPersistence() {
        var saved = ""
        val b = MemoryBook(storage = { saved = it })
        b.add(MemoryCategory.ALIAS, "brother", "Ali Khan", true)
        b.add(MemoryCategory.PROJECT, "App", "Building Kabir", true)
        assertEquals(2, b.all().size)
        assertEquals("Ali Khan", b.nickname("brother"))
        assertEquals(1, b.search("kabir", MemoryCategory.PROJECT).size)
        assertTrue(b.export().contains("Building Kabir"))
        assertEquals(2, MemoryBook(saved).all().size)
        b.clearCategory(MemoryCategory.ALIAS); assertEquals(1, b.all().size)
        b.clearAll(); assertTrue(b.all().isEmpty())
        assertEquals(MemoryCategory.PROJECT, MemoryCategory.parse("task"))
    }

    // 11 create custom routine, 12 run manually
    @Test fun customRoutineCreateAndRunManually() {
        val t = tools()
        user.yes = false
        assertFalse(run(t, Action.CreateRoutine("Gym", listOf(Action.SetVolume(VolumeStream.MEDIA, 80)), listOf("gym time"), "bolt")).ok)
        assertNull(routines.find("gym"))
        user.yes = true
        assertTrue(run(t, Action.CreateRoutine("Gym", listOf(Action.SetVolume(VolumeStream.MEDIA, 80), Action.OpenApp("youtube music")), listOf("gym time"), "bolt")).ok)
        assertFalse("duplicate", run(t, Action.CreateRoutine("gym", listOf(Action.Flashlight(TorchState.ON)), emptyList(), "bolt")).ok)
        val r = routines.find("Gym")!!
        assertTrue(t.runRoutine(r, Trigger.MANUAL).ok)
        val m = t.waitEnd()
        assertEquals(MissionState.COMPLETED, m.state)
        assertEquals(r.id, m.routineId)
        assertTrue(device.log.contains("volume MEDIA 80"))
        until("run recorded") { routines.runs(r.id).firstOrNull()?.takeIf { it.result != "Started" } }
        assertEquals(Trigger.MANUAL, routines.runs(r.id).first().trigger)
    }

    @Test fun routinePauseEditDeleteAndVoiceMatch() {
        val t = tools()
        run(t, Action.CreateRoutine("Gym", listOf(Action.Flashlight(TorchState.ON)), listOf("gym time"), "bolt"))
        assertEquals("Gym", t.matchRoutine("gym time")?.name)
        assertTrue(run(t, Action.PauseRoutine("Gym", true)).ok)
        assertNull(t.matchRoutine("gym time"))
        assertFalse(run(t, Action.RunRoutine("Gym")).ok)
        assertTrue(run(t, Action.PauseRoutine("Gym", false)).ok)
        assertTrue(run(t, Action.EditRoutine("Gym", "Workout", null, null)).ok)
        assertNotNull(routines.find("Workout"))
        user.yes = false
        assertFalse(run(t, Action.DeleteRoutine("Workout")).ok)
        assertNotNull(routines.find("Workout"))
        user.yes = true
        assertTrue(run(t, Action.DeleteRoutine("Workout")).ok)
        assertNull(routines.find("Workout"))
        assertFalse(run(t, Action.RunRoutine("nothing")).ok)
    }

    @Test fun routineStepsCanBeReorderedAndParametersEdited() {
        val steps = listOf<Action>(Action.SetBrightness(30), Action.SetVolume(VolumeStream.MEDIA, 20), Action.Timer(300, ""))
        assertEquals(listOf(steps[1], steps[0], steps[2]), ActionParams.move(steps, 0, 1))
        assertEquals(steps, ActionParams.move(steps, 0, 9))
        assertEquals(Action.SetBrightness(70), ActionParams.withNumber(steps[0], 70))
        assertEquals(Action.SetBrightness(100), ActionParams.withNumber(steps[0], 700)) // clamped, never out of range
        assertEquals(30, ActionParams.number(steps[0])!!.value)
    }

    // 13 scheduled routine
    @Test fun scheduleComputesNextFireTime() {
        val z = ZoneId.of("Asia/Kolkata")
        val s = Schedule(setOf(1, 3), 7, 30) // Mon, Wed
        val tue = ZonedDateTime.of(2026, 12, 8, 10, 0, 0, 0, z)
        val n = s.nextFire(tue)
        assertEquals(java.time.DayOfWeek.WEDNESDAY, n.dayOfWeek); assertEquals(7, n.hour); assertEquals(30, n.minute)
        val before = ZonedDateTime.of(2026, 12, 9, 6, 0, 0, 0, z)
        assertEquals(9, s.nextFire(before).dayOfMonth)
        assertEquals(14, s.nextFire(ZonedDateTime.of(2026, 12, 9, 7, 30, 0, 0, z)).dayOfMonth) // strictly after
        assertEquals(11, Schedule(emptySet(), 6, 0).nextFire(ZonedDateTime.of(2026, 12, 10, 6, 0, 0, 0, z)).dayOfMonth)
        val r = Routine("r1", "Study", emptyList(), listOf(Action.Timer(60, "")), schedule = s, shortcut = true)
        val back = Routines.decode(Routines.encode(listOf(r))).single()
        assertEquals(s, back.schedule); assertTrue(back.shortcut)
    }

    @Test fun defaultRoutinesExistAndSurviveStorage() {
        var saved = ""
        val b = RoutineBook(Persist({ null }, { saved = it }))
        assertTrue(b.list().map { it.name }.containsAll(listOf("Morning mode", "Night mode", "Study mode")))
        b.create("Mine", listOf(Action.Flashlight(TorchState.OFF)))
        val b2 = RoutineBook(Persist({ saved }, { }))
        assertNotNull(b2.find("Mine"))
        assertNotNull(b2.find("Study mode"))
    }

    // 14 missing permissions
    @Test fun missingPermissionFailsWithExplanationAndNoFalseSuccess() {
        device.granted.remove(Access.WRITE_SETTINGS)
        val t = tools()
        run(t, Action.Mission("Dim", listOf(Action.SetBrightness(20), Action.Timer(60, "")), "x"))
        val m = t.waitEnd()
        assertEquals(MissionState.FAILED, m.state)
        assertTrue(m.steps[0].error, m.steps[0].error.contains("system settings", true))
        assertEquals(StepState.SKIPPED, m.steps[1].state)
    }

    // 15 backend disconnected: routines, missions and memory commands still work locally
    @Test fun offlineCommandsWorkWithoutAiBackend() {
        val t = tools()
        val a = Assistant(null, pipeline, { book.relevant(it) }, agent = t)
        val r = runBlocking { a.handle("remember that my chemistry exam is on 12 January") }
        assertTrue(r.reply, r.offline)
        assertEquals(1, book.all().size)
        val s = runBlocking { a.handle("study mode") }
        assertTrue(s.reply, s.offline)
        assertEquals("Study mode", t.waitEnd().name)
        assertTrue(runBlocking { a.handle("mission status") }.offline)
        assertEquals(Action.MissionControl(MissionOp.PAUSE), OfflineIntents.parse("pause mission"))
        assertNull(OfflineIntents.parse("what is a mission statement"))
    }

    // 16 sensitive actions require confirmation
    @Test fun messagesCallsAndRemindersNeedApprovalInsideMissions() {
        device.contacts = listOf(Contact("1", "Ali Khan", listOf(PhoneNumber("+919876543210", "Mobile"))))
        val t = tools()
        user.yes = false
        run(t, Action.Mission("Msg", listOf(Action.Sms(Recipient("Ali Khan", null), "hi"), Action.Timer(60, "")), "x"))
        val m = t.waitEnd()
        assertEquals(MissionState.CANCELLED, m.state)
        assertTrue(device.log.none { it.startsWith("sms") || it.startsWith("timer") })
        assertTrue(user.asked.isNotEmpty())
        assertTrue(ActionText.needsConfirmation(Action.Reminder(5, "x")))
        assertTrue(ActionText.needsConfirmation(Action.WhatsApp(Recipient("a", null), "x")))
        assertFalse(ActionText.needsConfirmation(Action.SetBrightness(5)))
    }

    @Test fun missionWaitsForUserInputAndShowsIt() {
        val gate = CompletableDeferred<Boolean>()
        val inner = object : UserPrompter {
            override suspend fun pickContact(): Contact? = null
            override suspend fun confirm(title: String, detail: String) = gate.await()
            override suspend fun choose(title: String, options: List<String>): Int? = 0
        }
        val t = tools(u = ObservedPrompter(inner))
        run(t, Action.Mission("Wait", listOf(Action.Reminder(5, "drink water"), Action.Timer(60, "")), "x"))
        until("awaiting") { t.runner.current.value?.takeIf { it.state == MissionState.AWAITING_USER_INPUT || it.state == MissionState.AWAITING_APPROVAL } }
        gate.complete(true)
        assertEquals(MissionState.COMPLETED, t.waitEnd().state)
    }

    @Test fun onlyOneMissionAtATime() {
        val gate = CompletableDeferred<Unit>()
        val slow = object : DeviceGateway by device {
            override fun setBrightness(percent: Int): Outcome { runBlocking { gate.await() }; return device.setBrightness(percent) }
        }
        val p = ActionPipeline(slow, info, user, port) { ActionSettings() }
        val t = AgentTools(p, slow, user, book, { true }, routines, scope)
        assertTrue(run(t, Action.Mission("A", plan, "x")).ok)
        assertFalse(run(t, Action.Mission("B", plan, "x")).ok)
        gate.complete(Unit); t.waitEnd()
    }

    // Validation of the new tools
    @Test fun newToolArgumentsAreValidated() {
        fun p(n: String, a: String) = ToolValidator.parse(n, args(a))
        assertTrue(p("create_mission", """{"title":"Plan","steps":[{"tool":"set_brightness","args":{"percent":30}},{"tool":"create_timer","args":{"seconds":600}}]}""") is Parsed.Ok)
        assertTrue(p("create_mission", """{"title":"Plan","steps":[{"tool":"set_brightness","args":{"percent":30}}]}""") is Parsed.Invalid)
        assertTrue(p("create_mission", """{"title":"Plan","steps":[{"tool":"run_shell","args":{}},{"tool":"create_timer","args":{"seconds":60}}]}""") is Parsed.Invalid)
        assertTrue(p("create_mission", """{"title":"Plan","steps":[{"tool":"delete_memory","args":{"title":"x"}},{"tool":"create_timer","args":{"seconds":60}}]}""") is Parsed.Invalid)
        assertTrue(p("save_memory", """{"category":"note","title":"t","content":"c"}""") is Parsed.Ok)
        assertTrue(p("save_memory", """{"category":"bogus","title":"t","content":"c"}""") is Parsed.Invalid)
        assertTrue(p("save_memory", """{"title":"","content":"c"}""") is Parsed.Invalid)
        assertEquals(Parsed.Ok(Action.MissionControl(MissionOp.PAUSE)), p("pause_mission", "{}"))
        assertEquals(Parsed.Ok(Action.ListRoutines), p("list_routines", "{}"))
        assertTrue(p("run_routine", """{"name":"Study"}""") is Parsed.Ok)
        assertTrue(p("delete_routine", "{}") is Parsed.Invalid)
        assertTrue(p("plan_mission", """{"title":"Plan","steps":[{"tool":"set_brightness","args":{"percent":30}},{"tool":"create_timer","args":{"seconds":60}}]}""") is Parsed.Ok)
    }

    @Test fun codecRoundTripsMissionsAndRoutines() {
        val all = listOf<Action>(Action.SetBrightness(10), Action.SetVolume(VolumeStream.MEDIA, 5), Action.Timer(60, "t"), Action.Flashlight(TorchState.OFF),
            Action.OpenApp("youtube"), Action.Briefing(true), Action.ShowTasks, Action.SaveMemory(MemoryCategory.NOTE, "a", "b"))
        all.forEach { assertEquals(it, ActionCodec.decode(ActionCodec.encode(it)!!)) }
        assertNull(ActionCodec.decode(buildJsonObject { put("tool", "delete_memory"); put("args", buildJsonObject { put("title", "x") }) }))
    }
}
