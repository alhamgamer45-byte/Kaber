package com.kabir.core

/**
 * Deterministic execution: validate (already done) -> permission -> resolve -> confirm -> execute.
 */
class ActionPipeline(
    private val device: DeviceGateway,
    private val info: InfoGateway,
    private val user: UserPrompter,
    private val memory: MemoryPort,
    private val settings: () -> ActionSettings,
) {
    private var untrustedContentSeen = false

    /** Call at the start of every user request. */
    fun newTurn() { untrustedContentSeen = false }

    suspend fun run(action: Action): Outcome {
        // Web text could contain instructions. After reading it, side effects need an explicit yes.
        if (untrustedContentSeen && hasSideEffect(action) && !needsOwnConfirmation(action)) {
            if (!user.confirm("Allow this action?", "Kabir wants to act after reading web content:\n$action")) {
                return cancelled()
            }
        }
        return try {
            execute(action)
        } catch (e: SecurityException) {
            Outcome.failure("Android did not allow that action.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.failure("That action failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun execute(a: Action): Outcome = when (a) {
        is Action.OpenApp -> openApp(a.name)
        is Action.SearchContact -> if (!device.has(Access.CONTACTS)) needs(Access.CONTACTS) else {
            val found = lookup(NameQuery.parse(a.name).name)
            if (found.isEmpty()) Outcome.failure("No contact matches '${a.name}'.")
            else Outcome.success("Found: " + found.take(5).joinToString { it.name })
        }
        is Action.Dial -> reach(a.to) { who, number ->
            val direct = settings().directCall && !Phones.isEmergency(number)
            val verb = if (direct) "Call now" else "Open the dialer"
            when {
                !user.confirm("$verb for $who?", number) -> cancelled()
                !direct -> device.openDialer(number)
                !device.has(Access.CALL_PHONE) -> {
                    val opened = device.openDialer(number)
                    if (opened.ok) Outcome.success("Direct calling isn't allowed yet, so I only opened the dialer.") else opened
                }
                else -> device.callDirectly(number)
            }
        }
        is Action.Sms -> reach(a.to) { who, number ->
            if (!user.confirm("Prepare SMS to $who?", "$number\n\n${a.message}")) cancelled()
            else device.openSms(number, a.message)
        }
        is Action.WhatsApp -> reach(a.to) { who, number ->
            val intl = Phones.forWhatsApp(number, settings().countryCode)
            when {
                intl == null -> Outcome.failure("$number is not a valid WhatsApp number. Save it with a country code.")
                !user.confirm("Open WhatsApp chat with $who?", "+$intl\n\n${a.message}") -> cancelled()
                else -> device.openWhatsApp(intl, a.message)
            }
        }
        is Action.SetBrightness -> brightness { a.percent }
        is Action.AdjustBrightness -> brightness { current -> current + if (a.up) a.step else -a.step }
        is Action.SetVolume -> device.setVolume(a.stream, a.percent)
        is Action.AdjustVolume -> device.adjustVolume(a.stream, a.direction)
        is Action.Flashlight -> device.flashlight(a.state)
        is Action.OpenPanel -> device.openPanel(a.panel)
        is Action.OpenScreen -> device.openScreen(a.screen)
        is Action.Alarm -> device.setAlarm(a.hour, a.minute, a.label)
        is Action.Timer -> device.setTimer(a.seconds, a.label)
        is Action.Reminder ->
            if (!device.has(Access.NOTIFICATIONS)) needs(Access.NOTIFICATIONS)
            else device.scheduleReminder(a.inMinutes, a.text)
        is Action.Event -> device.createEvent(a.title, a.start, a.durationMinutes, a.location)
        Action.Battery -> device.battery()
        Action.DeviceInfo -> device.deviceInfo()
        Action.CurrentTime -> device.currentTime()
        is Action.Weather -> info.weather(a.place).also { untrustedContentSeen = true }
        is Action.Research -> info.research(a.topic, a.mode).also { untrustedContentSeen = true }
        is Action.Remember -> remember(a.key, a.value)
        // Multi-step work is run by MissionRunner, which calls back into run() for every step.
        is Action.AgentAction -> Outcome.failure("That is handled by the agent tools, not as a single action.")
        is Action.Briefing -> info.briefing(a.speak)
        Action.ShowTasks -> showTasks()
    }

    private suspend fun openApp(name: String): Outcome {
        val matches = AppMatcher.match(name, device.launchableApps())
        return when {
            matches.isEmpty() -> Outcome.failure("I couldn't find an app called '$name' on this phone.")
            matches.size == 1 -> device.launch(matches[0])
            else -> {
                val i = user.choose("Which app?", matches.map { it.label })
                if (i == null || i !in matches.indices) cancelled() else device.launch(matches[i])
            }
        }
    }

    private suspend fun lookup(name: String): List<Contact> =
        device.findContacts(memory.nickname(name) ?: name)

    private suspend fun reach(to: Recipient, block: suspend (String, String) -> Outcome): Outcome {
        val dictated = to.number
        if (dictated != null) return block(to.name ?: dictated, dictated)
        val spoken = to.name ?: return Outcome.failure("Who should I contact?")
        val found: List<Contact>
        val wanted: NameQuery
        if (device.has(Access.CONTACTS)) {
            // A saved alias is checked against the full phrase first, then without "mobile number".
            wanted = if (memory.nickname(spoken) != null) NameQuery(spoken, null) else NameQuery.parse(spoken)
            found = lookup(wanted.name).filter { it.numbers.isNotEmpty() }
            if (found.isEmpty()) return Outcome.failure("I found no contact with a number for '${wanted.name}'.")
        } else {
            wanted = NameQuery.parse(spoken)
            when (user.choose("Contacts access is off", listOf("Pick the contact myself", "Allow contacts access"))) {
                0 -> found = listOfNotNull(user.pickContact())
                1 -> return needs(Access.CONTACTS)
                else -> return cancelled()
            }
            if (found.isEmpty()) return cancelled()
        }
        // One row per person and distinct number, so the user picks exactly what gets used.
        val all = found.flatMap { c ->
            c.numbers.distinctBy { Phones.digits(it.number).takeLast(10) }.map { c to it }
        }
        val labelled = all.filter { wanted.label != null && it.second.label.lowercase().contains(wanted.label) }
        val rows = labelled.ifEmpty { all }
        val index = if (rows.size == 1) 0
        else user.choose("Which one?", rows.map { (c, p) -> "${c.name} · ${p.label} · ${p.number}" })
        return if (index == null || index !in rows.indices) cancelled()
        else block(rows[index].first.name, rows[index].second.number)
    }

    private fun brightness(target: (Int) -> Int): Outcome {
        if (!device.has(Access.WRITE_SETTINGS)) return needs(Access.WRITE_SETTINGS)
        val current = device.brightnessPercent() ?: return Outcome.failure("I couldn't read the current brightness.")
        return device.setBrightness(Levels.clampBrightness(target(current)))
    }

    private suspend fun remember(key: String, value: String): Outcome = when {
        !memory.enabled -> Outcome.failure("Memory is turned off. You can enable it in Settings.")
        MemoryPolicy.isSensitive(key, value) -> Outcome.failure("I don't store passwords, OTPs or payment details.")
        !user.confirm("Remember this?", "$key: $value") -> cancelled()
        else -> memory.save(key, value)
    }

    private fun showTasks(): Outcome {
        val tasks = memory.tasks()
        return if (tasks.isEmpty()) Outcome.success("You have no saved tasks.")
        else Outcome.success("Pending tasks: " + tasks.joinToString("; "))
    }

    private fun needs(access: Access): Outcome {
        device.request(access)
        return Outcome.failure(access.explanation)
    }

    private fun cancelled() = Outcome.failure("Cancelled. Nothing was done.")

    private fun needsOwnConfirmation(a: Action) =
        a is Action.Dial || a is Action.Sms || a is Action.WhatsApp || a is Action.Remember

    private fun hasSideEffect(a: Action) = when (a) {
        Action.Battery, Action.DeviceInfo, Action.CurrentTime, Action.ShowTasks, is Action.Briefing -> false
        is Action.Weather, is Action.Research, is Action.SearchContact -> false
        else -> true
    }
}
