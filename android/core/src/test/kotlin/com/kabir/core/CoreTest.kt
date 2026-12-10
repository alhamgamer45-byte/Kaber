package com.kabir.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FakeDevice : DeviceGateway {
    val log = mutableListOf<String>()
    var granted = Access.entries.toMutableSet()
    var level = 50
    var contacts = listOf<Contact>()
    var apps = listOf(InstalledApp("YouTube", "yt"), InstalledApp("YouTube Music", "ytm"), InstalledApp("Chrome", "c"))
    private fun done(s: String): Outcome { log += s; return Outcome.success(s) }
    override fun has(access: Access) = access in granted
    override fun request(access: Access) { log += "request $access" }
    override fun launchableApps() = apps
    override fun launch(app: InstalledApp) = done("launch ${app.packageName}")
    override fun brightnessPercent() = level
    override fun setBrightness(percent: Int): Outcome { level = percent; return done("brightness $percent") }
    override fun setVolume(stream: VolumeStream, percent: Int) = done("volume $stream $percent")
    override fun adjustVolume(stream: VolumeStream, direction: Direction) = done("volume $stream $direction")
    override fun flashlight(state: TorchState) = done("torch $state")
    override fun openPanel(panel: Panel) = done("panel $panel")
    override fun openScreen(screen: Screen) = done("screen $screen")
    override fun setAlarm(hour: Int, minute: Int, label: String) = done("alarm $hour:$minute")
    override fun setTimer(seconds: Int, label: String) = done("timer $seconds")
    override fun scheduleReminder(inMinutes: Int, text: String) = done("reminder $inMinutes")
    override fun createEvent(title: String, start: String, durationMinutes: Int, location: String) = done("event")
    override fun battery() = done("battery 80")
    override fun deviceInfo() = done("info")
    override fun currentTime() = done("time")
    override suspend fun findContacts(query: String) = ContactMatcher.match(query, contacts)
    override fun openDialer(number: String) = done("dial $number")
    override fun callDirectly(number: String) = done("call $number")
    override fun openSms(number: String, message: String) = done("sms $number")
    override fun openWhatsApp(internationalDigits: String, message: String) = done("wa $internationalDigits")
}

class FakeUser(var yes: Boolean = true, var pick: Int? = 0) : UserPrompter {
    val asked = mutableListOf<String>()
    var picked: Contact? = null
    override suspend fun pickContact() = picked
    override suspend fun confirm(title: String, detail: String): Boolean { asked += title; return yes }
    override suspend fun choose(title: String, options: List<String>): Int? { asked += title; return pick }
}

class CoreTest {
    private val device = FakeDevice()
    private val user = FakeUser()
    private var settings = ActionSettings()
    private var memoryOn = true
    private val memory = object : MemoryPort {
        override val enabled get() = memoryOn
        override fun nickname(name: String) = if (name == "brother") "Ali Khan" else null
        override fun save(key: String, value: String) = Outcome.success("saved")
    }
    private val info = object : InfoGateway {
        override suspend fun weather(place: String) = Outcome.success("sunny")
        override suspend fun research(topic: String, mode: ResearchMode) = Outcome.success("report")
    }
    private val pipeline = ActionPipeline(device, info, user, memory) { settings }
    private fun run(a: Action) = runBlocking { pipeline.run(a) }
    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject
    private fun contact(id: String, name: String, vararg n: String) = Contact(id, name, n.map { PhoneNumber(it, "Mobile") })

    // Intent recognition (offline parser)
    @Test fun hinglishAndHindiCommands() {
        assertEquals(Action.OpenApp("youtube"), OfflineIntents.parse("Kabir, YouTube kholo."))
        assertEquals(Action.OpenApp("youtube"), OfflineIntents.parse("Hey Kabir, open YouTube"))
        assertEquals(Action.SetBrightness(50), OfflineIntents.parse("Kabir, brightness 50 percent kar do"))
        assertEquals(Action.Dial(Recipient("ali", null)), OfflineIntents.parse("Kabir, Ali ko call lagao"))
        assertEquals(Action.Flashlight(TorchState.OFF), OfflineIntents.parse("Kabir, flashlight band kar do"))
        assertEquals(Action.Flashlight(TorchState.ON), OfflineIntents.parse("torch chalu karo"))
        assertEquals(Action.Alarm(6, 0, ""), OfflineIntents.parse("Kabir, mujhe kal subah 6 baje ka alarm lagana hai"))
        assertEquals(Action.Alarm(19, 30, ""), OfflineIntents.parse("set alarm 7:30 pm"))
        assertEquals(Action.OpenApp("यूट्यूब"), OfflineIntents.parse("कबीर यूट्यूब खोलो"))
        assertEquals(Action.Timer(300, ""), OfflineIntents.parse("5 minute ka timer lagao"))
    }

    @Test fun parserRefusesWhenUnsure() {
        assertNull(OfflineIntents.parse("tell me about black holes"))
        assertNull(OfflineIntents.parse("Ali ko call mat karo"))
        assertNull(OfflineIntents.parse("don't open youtube"))
        assertNull(OfflineIntents.parse("set alarm for 6 baje"))
        assertNull(OfflineIntents.parse("how do I call someone abroad"))
    }

    // Validation
    @Test fun rejectsBadToolArguments() {
        val bad = listOf(
            "run_shell" to """{"cmd":"rm -rf /"}""",
            "set_brightness" to """{"percent":150}""",
            "set_brightness" to """{"percent":"max"}""",
            "create_alarm" to """{"hour":24,"minute":0}""",
            "open_app" to """{}""",
            "open_app" to """{"app_name":null}""",
            "dial_contact" to """{"phone_number":"*#06#;ls"}""",
            "open_settings_panel" to """{"panel":"developer_root"}""",
        )
        bad.forEach { (n, a) -> assertTrue("$n $a", ToolValidator.parse(n, args(a)) is Parsed.Invalid) }
        assertEquals(Parsed.Ok(Action.SetBrightness(70)), ToolValidator.parse("set_brightness", args("""{"percent":70}""")))
    }

    // Contacts
    @Test fun contactMatchingTiers() {
        val all = listOf(contact("1", "Ahmed", "1"), contact("2", "Ahmed Khan", "2"), contact("3", "Mohammed Ali", "3"))
        assertEquals(listOf("Ahmed"), ContactMatcher.match("ahmed", all).map { it.name })
        assertEquals(listOf("Mohammed Ali"), ContactMatcher.match("Ali", all).map { it.name })
        assertEquals(2, ContactMatcher.match("Ahm", all).size)
        assertTrue(ContactMatcher.match("Zoya", all).isEmpty())
    }

    @Test fun whatsappNumbers() {
        assertEquals("919876543210", Phones.forWhatsApp("98765 43210", "91"))
        assertEquals("919876543210", Phones.forWhatsApp("09876543210", "91"))
        assertEquals("447700900123", Phones.forWhatsApp("+44 7700 900123", "91"))
        assertNull(Phones.forWhatsApp("1234", "91"))
    }

    // Confirmation flow and permissions
    @Test fun callNeedsConfirmationAndUsesDialer() {
        device.contacts = listOf(contact("1", "Ahmed", "9876543210"))
        user.yes = false
        assertFalse(run(Action.Dial(Recipient("Ahmed", null))).ok)
        assertTrue(device.log.isEmpty())
        user.yes = true
        run(Action.Dial(Recipient("Ahmed", null)))
        assertEquals(listOf("dial 9876543210"), device.log)
    }

    @Test fun duplicateContactsAskAndCancelDoesNothing() {
        device.contacts = listOf(contact("1", "Ali Khan", "111"), contact("2", "Ali Raza", "222"))
        user.pick = null
        assertFalse(run(Action.Sms(Recipient("Ali", null), "hi")).ok)
        assertTrue(device.log.isEmpty())
        user.pick = 1
        run(Action.Sms(Recipient("Ali", null), "hi"))
        assertEquals(listOf("sms 222"), device.log)
    }

    @Test fun directCallNeverForEmergencyNumbers() {
        settings = ActionSettings(directCall = true)
        run(Action.Dial(Recipient(null, "112")))
        run(Action.Dial(Recipient(null, "9876543210")))
        assertEquals(listOf("dial 112", "call 9876543210"), device.log)
    }

    @Test fun nicknameResolvesLocally() {
        device.contacts = listOf(contact("1", "Ali Khan", "9876543210"))
        run(Action.WhatsApp(Recipient("brother", null), "hello"))
        assertEquals(listOf("wa 919876543210"), device.log)
    }

    @Test fun missingPermissionBlocksAction() {
        device.granted.clear()
        assertFalse(run(Action.SetBrightness(40)).ok)
        assertFalse(run(Action.Dial(Recipient("Ahmed", null))).ok)
        user.pick = 1
        run(Action.Dial(Recipient("Ahmed", null)))
        assertEquals(listOf("request WRITE_SETTINGS", "request CONTACTS"), device.log.distinct())
    }

    // Device logic
    @Test fun brightnessIsClamped() {
        run(Action.SetBrightness(0)); assertEquals(1, device.level)
        device.level = 90
        run(Action.AdjustBrightness(true, 20)); assertEquals(100, device.level)
        assertEquals(255, Levels.toRaw(100, 1, 255))
        assertEquals(50, Levels.toPercent(Levels.toRaw(50, 1, 255), 1, 255))
    }

    @Test fun appMatching() {
        run(Action.OpenApp("youtube"))
        run(Action.OpenApp("यूट्यूब"))
        assertEquals(listOf("launch yt", "launch yt"), device.log)
        assertFalse(run(Action.OpenApp("Snapchat")).ok)
    }

    @Test fun actionsAfterWebContentNeedApproval() {
        user.yes = false
        pipeline.newTurn()
        run(Action.Research("x", ResearchMode.QUICK))
        assertFalse(run(Action.Flashlight(TorchState.ON)).ok)
        pipeline.newTurn()
        assertTrue(run(Action.Flashlight(TorchState.ON)).ok)
    }

    @Test fun memoryPolicy() {
        assertFalse(run(Action.Remember("bank password", "abc")).ok)
        assertFalse(run(Action.Remember("card", "4111 1111 1111 1111")).ok)
        assertTrue(run(Action.Remember("language", "Hinglish")).ok)
        memoryOn = false
        assertFalse(run(Action.Remember("language", "Hindi")).ok)
    }

    // Conversation loop and API errors
    private fun blocks(json: String) = Json.parseToJsonElement(json).jsonArray

    @Test fun toolResultsGoBackToTheModel() = runBlocking {
        val sent = mutableListOf<JsonArray>()
        val ai = AiClient { m, _ ->
            sent += m
            if (sent.size == 1) blocks("""[{"type":"tool_use","id":"t1","name":"set_brightness","input":{"percent":500}}]""")
            else blocks("""[{"type":"text","text":"That value is out of range."}]""")
        }
        assertEquals("That value is out of range.", Assistant(ai, pipeline).handle("brightness 500").reply)
        val result = sent[1].last().jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("true", result["is_error"]!!.jsonPrimitive.content)
        assertTrue(device.log.isEmpty())
    }

    @Test fun backendFailureFallsBackOffline() = runBlocking {
        val turn = Assistant(AiClient { _, _ -> error("No internet connection.") }, pipeline).handle("torch on")
        assertTrue(turn.offline)
        assertEquals(listOf("torch ON"), device.log)
    }

    @Test fun failureAfterAnActionDoesNotRepeatIt() = runBlocking {
        var calls = 0
        val ai = AiClient { _, _ ->
            if (++calls == 1) blocks("""[{"type":"tool_use","id":"t1","name":"toggle_flashlight","input":{"state":"toggle"}}]""")
            else error("Timed out.")
        }
        Assistant(ai, pipeline).handle("toggle torch")
        assertEquals(listOf("torch TOGGLE"), device.log)
    }

    // Research formatting
    @Test fun reportFormattingDropsUnsafeLinks() {
        val r = Report.fromJson(args("""{"topic":"AI","overview":"o","findings":["a [1]"],"uncertainties":[],
            "sources":[{"id":1,"title":"T","url":"https://example.com","date":null},{"id":2,"title":"x","url":"javascript:alert(1)"}]}"""))
        assertEquals(1, r.sources.size)
        assertTrue(r.toDisplayText().contains("• a [1]"))
        assertFalse(r.toDisplayText().contains("Uncertain"))
    }

    @Test fun spokenVariationsAndHindiScript() {
        val all = listOf(contact("1", "Ahmed", "1"), contact("2", "Mohammed Ali", "2"), contact("3", "Rahul", "3"), contact("4", "Papa", "4"))
        assertEquals(listOf("Ahmed"), ContactMatcher.match("अहमद", all).map { it.name })
        assertEquals(listOf("Ahmed"), ContactMatcher.match("Ahmad", all).map { it.name })
        assertEquals(listOf("Mohammed Ali"), ContactMatcher.match("मोहम्मद", all).map { it.name })
        assertEquals(listOf("Rahul"), ContactMatcher.match("राहुल", all).map { it.name })
        assertEquals(listOf("Papa"), ContactMatcher.match("father", all).map { it.name })
        assertTrue(ContactMatcher.match("Zoya", all).isEmpty())
    }

    @Test fun numberTypeIsHonoured() {
        device.contacts = listOf(Contact("1", "Rahul", listOf(PhoneNumber("111", "Home"), PhoneNumber("222", "Mobile"))))
        val action = OfflineIntents.parse("Call Rahul mobile number") as Action.Dial
        run(action)
        assertEquals(listOf("dial 222"), device.log)
    }

    @Test fun deniedContactsOffersPicker() {
        device.granted.remove(Access.CONTACTS)
        user.picked = contact("9", "Ahmed", "9876543210")
        run(Action.Dial(Recipient("Ahmed", null)))
        assertEquals(listOf("dial 9876543210"), device.log)
    }

    @Test fun directCallWithoutPermissionFallsBackToDialer() {
        settings = ActionSettings(directCall = true)
        device.granted.remove(Access.CALL_PHONE)
        val result = run(Action.Dial(Recipient(null, "9876543210")))
        assertTrue(result.message.contains("only opened the dialer"))
        assertEquals(listOf("dial 9876543210"), device.log)
    }

    @Test fun requestedToolNamesAreAccepted() {
        assertTrue(ToolValidator.parse("prepare_call", args("""{"contact_name":"Ali"}""")) is Parsed.Ok)
        assertTrue(ToolValidator.parse("start_research", args("""{"topic":"AI"}""")) is Parsed.Ok)
        assertEquals(Action.SearchContact("ali"), OfflineIntents.parse("Find Ali"))
    }

    @Test fun offlineQuestionIsANoticeNotAnAnswer() = runBlocking {
        assertTrue(Assistant(null, pipeline).handle("What is artificial intelligence?").notice)
    }

    @Test fun connectionStatusIsNeverFakedOnline() {
        assertEquals(Connection.NOT_CONFIGURED, ConnectionRules.classify(false, true, 200, true))
        assertEquals(Connection.NO_INTERNET, ConnectionRules.classify(true, false, null, null))
        assertEquals(Connection.AUTH_ERROR, ConnectionRules.classify(true, true, 401, null))
        assertEquals(Connection.UNREACHABLE, ConnectionRules.classify(true, true, null, null))
        assertEquals(Connection.AI_UNAVAILABLE, ConnectionRules.classify(true, true, 200, false))
        assertEquals(Connection.ONLINE, ConnectionRules.classify(true, true, 200, true))
    }

    @Test fun markdownBlocksAndLinks() {
        val b = Markdown.blocks("## Title\ntext **bold**\n\n- one\n```kotlin\nval a = 1\n```")
        assertEquals(4, b.size)
        assertEquals(Block.Code("kotlin", "val a = 1"), b[3])
        val s = Markdown.spans("see https://a.example. and [x](javascript:alert(1))")
        assertEquals(listOf("https://a.example"), s.mapNotNull { it.url })
    }
}
