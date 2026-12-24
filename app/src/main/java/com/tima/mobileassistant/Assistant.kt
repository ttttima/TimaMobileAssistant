package com.tima.mobileassistant

import android.Manifest
import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class Option(val label: String, val detail: String = "", val action: () -> Unit)

/** Something ready to be carried out. [person] already holds what is remembered if it works. */
sealed interface Plan {
    val person: Person

    data class Message(
        override val person: Person,
        val roomId: String,
        val app: String,
        val chatTitle: String,
        val text: String,
    ) : Plan

    data class Call(override val person: Person, val number: String) : Plan
}

/** Compared by identity: a tap only counts for the step it was made on. */
sealed class Step {
    class Listening : Step()
    class Typing(val text: String) : Step()
    class Thinking : Step()
    class Pick(val title: String, val note: String, val options: List<Option>) : Step()
    class Confirm(val plan: Plan, seconds: Int?) : Step() {
        /** Null: waits for a tap. */
        var secondsLeft by mutableStateOf(seconds)
    }
    class Edit(val plan: Plan.Message) : Step()
    class Working(val text: String) : Step()
    class Done(val text: String) : Step()
    class Failed(val text: String, val options: List<Option> = emptyList()) : Step()
}

/** The flow from words to a sent message or a call. Main thread only. */
class Assistant(private val context: Context, private val host: Host) : Speech.Events {
    /** What only the screen can do. The suspending ones wait for the user. */
    interface Host {
        val locked: Boolean
        suspend fun unlock(): Boolean
        fun has(permission: String): Boolean
        suspend fun allow(permission: String): Boolean
        suspend fun pickNumber(): Phone?
        /** False when the app isn't installed. */
        fun openApp(packageName: String): Boolean
        fun openSettings()
        fun close()
    }

    var step by mutableStateOf<Step>(Step.Listening())
        private set
    var heard by mutableStateOf("")
        private set
    var micReady by mutableStateOf(false)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var language by mutableStateOf("")
        private set

    /** The countdown only runs while the screen is in front. */
    var inFront = false

    private val prefs = Prefs(context)
    private val speech = Speech(context, this)
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ ->
            if (!stopped) step = Step.Failed("Something went wrong. Nothing was sent")
        }
    )
    private var job: Job? = null
    private var retry: () -> Unit = {}
    private var chats: Deferred<Result<List<Chat>>>? = null
    private var stopped = false

    init {
        language = prefs.language
    }

    fun begin() {
        stopped = false
        loadChats()
        listen()
    }

    /** Ends everything that hasn't been handed over yet. A message already being sent still finishes. */
    fun stop() {
        stopped = true
        job?.cancel()
        speech.stop()
        level = 0f
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    fun listen() {
        heard = ""
        go(Step.Listening()) {
            if (!allowed(Manifest.permission.RECORD_AUDIO, "Can't hear you without the microphone. Allow it, or type")) return@go
            val names = io { prefs.people }.flatMap { it.names }
            speech.start(language, names)
        }
    }

    fun switchLanguage(code: String) {
        language = code
        prefs.language = code
        listen()
    }

    fun type() = go(Step.Typing(heard)) {}

    fun submit(from: Step, text: String) {
        if (isCurrent(from) && text.isNotBlank()) handle(listOf(text.trim()))
    }

    fun choose(from: Step, option: Option) {
        if (isCurrent(from)) option.action()
    }

    fun edit(from: Step.Confirm) {
        if (isCurrent(from) && from.plan is Plan.Message) go(Step.Edit(from.plan)) {}
    }

    fun finishEdit(from: Step.Edit, text: String) {
        val styled = MessageStyle.apply(text)
        if (isCurrent(from) && styled.isNotBlank()) go { confirm(from.plan.copy(text = styled), sure = true) }
    }

    fun confirmNow(from: Step.Confirm) {
        if (isCurrent(from)) execute(from)
    }

    override fun onListening() { micReady = true }
    override fun onText(text: String) { heard = text }
    override fun onFinal(alternatives: List<String>) = handle(alternatives)
    override fun onLevel(level: Float) { this.level = level }
    override fun onSpeechError(message: String) = go { step = Step.Failed(message) }

    private fun isCurrent(from: Step) = step === from && !stopped

    /** Replaces whatever was going on, so there is never more than one thing in progress. */
    private fun go(first: Step = Step.Thinking(), block: suspend () -> Unit) {
        if (stopped) return
        job?.cancel()
        speech.stop()
        level = 0f
        micReady = false
        retry = { go(first, block) }
        step = first
        job = scope.launch { block() }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun loadChats() {
        chats = scope.async { io { Beeper.chats(context, limit = 500) } }
    }

    private fun handle(texts: List<String>) {
        heard = texts.first()
        go {
            val people = io { prefs.people }
            // Titles only help to spot names here, so a slow Beeper isn't worth waiting for.
            val titles = withTimeoutOrNull(2_000) { chats?.await() }?.getOrNull().orEmpty().filter { it.oneToOne }.map { it.title }
            val (text, parsed) = withContext(Dispatchers.Default) {
                val known = HashMap<String, Boolean>()
                val isKnown = { name: String ->
                    known.getOrPut(name) {
                        Matching.people(name, people).isNotEmpty() || titles.any { Names.matchesTitle(name, it) }
                    }
                }
                bestReading(texts, isKnown) { Commands.parse(it, isKnown) }
            }
            heard = text
            var understood: Result<Command>? = null
            if (needsAi(parsed)) {
                val key = io { prefs.apiKey }
                if (!key.isNullOrBlank()) understood = io { Claude.understand(key, text) }
            }
            when (val outcome = settle(parsed, understood)) {
                is Outcome.Run -> run(outcome.command)
                is Outcome.Explain -> step = Step.Failed(
                    outcome.text,
                    if (outcome.offerSettings) listOf(Option("Open settings") { openSettings() }) else emptyList(),
                )
            }
        }
    }

    private suspend fun run(command: Command) {
        val who = when (command) {
            is Command.Message -> command.who
            is Command.Call -> {
                if (command.app != null) return appCall(command, command.app)
                command.who
            }
            Command.Unknown -> return
        }
        val people = io { prefs.people }
        when (who) {
            Who.Last -> {
                val last = prefs.lastPersonId
                val person = people.find { it.id == last }
                if (person == null) askWho(command, people) else continueWith(command, person)
            }
            is Who.Named -> {
                val matches = Matching.people(who.spoken, people)
                if (matches.size > 1) {
                    step = Step.Pick("Which ${who.spoken}?", "", matches.map { personOption(command, it) })
                } else {
                    continueWith(command, matches.firstOrNull())
                }
            }
        }
    }

    private suspend fun continueWith(command: Command, person: Person?) = when (command) {
        is Command.Message -> message(command, person)
        is Command.Call -> call(command, person)
        Command.Unknown -> Unit
    }

    /** [learn] is a so far unknown name that this person is from now on known by. */
    private fun personOption(command: Command, person: Person, learn: String? = null) =
        Option(person.nickname, person.platform?.label.orEmpty()) {
            go {
                val picked = person.withAlias(basicForm(learn, person.chatTitle.orEmpty()))
                if (picked != person) io { prefs.save(picked) }
                continueWith(command, picked)
            }
        }

    /** "Him" or "her" with nobody to refer to. */
    private suspend fun askWho(command: Command, people: List<Person>) {
        val saved = people.map { personOption(command, it) }
        val other = Option("Someone else") { go { if (command is Command.Message) pickChat(command, null, emptyList()) else pickContact(null, null) } }
        if (saved.isEmpty() && command is Command.Message) return pickChat(command, null, emptyList())
        if (unlocked("Unlock the phone to choose a person")) step = Step.Pick("Who do you mean?", "", saved + other)
    }

    private suspend fun message(command: Command.Message, person: Person?) {
        val draft = command.draft ?: return
        if (!Beeper.isInstalled(context)) {
            step = Step.Failed("Beeper isn't installed. Install it and sign in, then try again")
            return
        }
        if (person?.roomId != null && (command.platform == null || command.platform == person.platform)) {
            val app = person.platform?.label ?: "Beeper"
            val plan = Plan.Message(person, person.roomId, app, person.chatTitle ?: person.nickname, MessageStyle.apply(draft.text))
            return confirm(plan, draft.sure)
        }
        val all = readChats() ?: return
        val spoken = command.spoken ?: person?.nickname ?: return pickChat(command, person, emptyList())
        val match = withContext(Dispatchers.Default) {
            Matching.chat(spoken, person, command.platform, all, System.currentTimeMillis())
        }
        when (match) {
            // While locked, only saved people can be reached. Guessing names must not reveal chats.
            is ChatMatch.Found -> if (person != null || unlocked("Unlock the phone to message someone new")) {
                confirm(planFor(command, person, match.chat, draft), draft.sure)
            }
            is ChatMatch.Unsure -> pickChat(command, person, match.options)
        }
    }

    private suspend fun planFor(command: Command.Message, person: Person?, chat: Chat, draft: Draft) = Plan.Message(
        linked(person, command.spoken, chat, io { prefs.people }),
        chat.roomId,
        chat.app,
        chat.title,
        MessageStyle.apply(draft.text),
    )

    private suspend fun pickChat(command: Command.Message, person: Person?, likely: List<Chat>) {
        val draft = command.draft ?: return
        val all = readChats() ?: return
        if (!unlocked("Unlock the phone to choose from your chats")) return
        val direct = all.filter { it.oneToOne && (command.platform == null || command.platform.matches(it.protocol)) }
        val others = direct.filter { chat -> likely.none { it.roomId == chat.roomId } }.sortedByDescending { it.lastActivity }
        fun options(chats: List<Chat>) = chats.map { chat ->
            Option(chat.title.ifBlank { "(no name)" }, chat.describe()) {
                go {
                    val plan = planFor(command, person, chat, draft)
                    io { prefs.save(plan.person) }
                    confirm(plan, draft.sure)
                }
            }
        }
        val people = if (person == null) io { prefs.people }.map { personOption(command, it, learn = command.spoken) } else emptyList()
        val options = options(likely) + people + options(others)
        if (options.isEmpty()) {
            step = Step.Failed("No direct chats${command.platform?.let { " on ${it.label}" }.orEmpty()} found in Beeper. Open Beeper and check that the app is connected")
            return
        }
        val name = person?.nickname ?: command.spoken
        val title = when {
            name == null -> "Who do you mean?"
            likely.isEmpty() -> "Can't find a chat with $name"
            else -> "Not sure which $name"
        }
        val remembered = if (person?.roomId == null) " Your choice will be remembered." else ""
        step = Step.Pick(title, "Nothing is sent yet.$remembered", options)
    }

    private suspend fun readChats(): List<Chat>? {
        if (!allowed(Beeper.READ, "Can't find the chat without access to Beeper. Allow it and try again")) return null
        var result = withTimeoutOrNull(10_000) { chats?.await() }
        if (result == null || result.isFailure) {
            loadChats()
            result = withTimeoutOrNull(10_000) { chats?.await() }
        }
        result?.getOrNull()?.let { return it }
        step = Step.Failed(result?.exceptionOrNull()?.message ?: "Couldn't read your chats. Open Beeper and try again", listOf(tryAgain()))
        return null
    }

    private fun appCall(command: Command.Call, app: Platform) {
        val open = app.packageName?.let { name ->
            Option("Open ${app.label}") {
                go {
                    if (unlocked("Unlock the phone to open ${app.label}")) {
                        if (host.openApp(name)) host.close() else step = Step.Failed("${app.label} isn't installed")
                    }
                }
            }
        }
        val normal = Option("Normal call") { go { run(command.copy(app = null)) } }
        step = Step.Failed("${app.label} calls aren't supported", listOfNotNull(open, normal))
    }

    private suspend fun call(command: Command.Call, person: Person?) {
        val spoken = (command.who as? Who.Named)?.spoken
        if (person?.number != null) return confirm(Plan.Call(person, person.number), sure = true)
        val names = (listOfNotNull(spoken) + person?.names.orEmpty()).distinct()
        val who = person?.nickname ?: spoken ?: return pickContact(null, null)
        val fromContacts = Option("Choose from contacts") { go { pickContact(person, spoken) } }

        if (!host.has(Manifest.permission.READ_CONTACTS)) {
            if (!unlocked("Unlock the phone to find $who in your contacts")) return
            if (!host.allow(Manifest.permission.READ_CONTACTS)) {
                step = Step.Failed("Can't look up $who without access to contacts", listOf(fromContacts, tryAgain()))
                return
            }
        }
        val phones = io { PhoneCalls.numbers(context).map { Matching.phones(names, it) } }.getOrElse {
            step = Step.Failed(it.message ?: "Couldn't read your contacts. Try again", listOf(fromContacts))
            return
        }
        when (phones.size) {
            0 -> step = Step.Failed("No number found for $who", listOf(fromContacts))
            1 -> if (person != null || unlocked("Unlock the phone to call someone new")) confirm(Plan.Call(numbered(person, spoken, phones[0], io { prefs.people }), phones[0].number), sure = true)
            else -> if (unlocked("Unlock the phone to choose a number")) {
                step = Step.Pick(
                    "Which number for $who?",
                    "Your choice will be remembered.",
                    phones.map { Option(it.contactName, listOf(it.label, it.number).filter(String::isNotBlank).joinToString(", ")) { go { usePhone(person, spoken, it) } } } + fromContacts,
                )
            }
        }
    }

    private suspend fun pickContact(person: Person?, spoken: String?) {
        if (!unlocked("Unlock the phone to open your contacts")) return
        val phone = host.pickNumber()
        if (phone == null) step = Step.Failed("No number was chosen", listOf(tryAgain()))
        else usePhone(person, spoken, phone)
    }

    private suspend fun usePhone(person: Person?, spoken: String?, phone: Phone) {
        val chosen = numbered(person, spoken, phone, io { prefs.people })
        io { prefs.save(chosen) }
        confirm(Plan.Call(chosen, phone.number), sure = true)
    }

    /** [sure] starts the countdown. Otherwise nothing happens without a tap. */
    private suspend fun confirm(plan: Plan, sure: Boolean) {
        if (plan is Plan.Message && plan.text.isBlank()) {
            step = Step.Edit(plan)
            return
        }
        // Asked for now, so that no dialog interrupts the countdown.
        val ready = when (plan) {
            is Plan.Message -> allowed(Beeper.SEND, "Can't send without access to Beeper. Allow it and try again")
            is Plan.Call -> allowed(Manifest.permission.CALL_PHONE, "Can't call without the phone permission. Allow it and try again")
        }
        if (!ready) return
        val confirm = Step.Confirm(plan, if (sure) prefs.countdownSeconds else null)
        step = confirm
        var left = confirm.secondsLeft ?: return
        while (left > 0 || !inFront) {
            delay(if (left > 0) 1_000 else 100)
            if (inFront && left > 0) confirm.secondsLeft = --left
        }
        execute(confirm)
    }

    /** Leaves [from] before anything starts, so one confirmation can never run twice. */
    private fun execute(from: Step.Confirm) {
        if (!isCurrent(from)) return
        val plan = from.plan
        val working = Step.Working(if (plan is Plan.Message) "Sending…" else "Calling ${plan.person.nickname}…")
        step = working
        job?.cancel()
        val app = context.applicationContext
        // Also when it fails: "her" must never mean the person before this one.
        prefs.lastPersonId = plan.person.id
        // Not tied to the screen: closing it must not lose track of a message on its way.
        appScope.launch {
            val result = io {
                val result = when (plan) {
                    is Plan.Message -> Beeper.send(app, plan.roomId, plan.text)
                    is Plan.Call -> PhoneCalls.call(app, plan.number)
                }
                // Failing to remember the person must not look like a failed message.
                if (result.isSuccess) runCatching { prefs.save(plan.person) }
                result
            }
            val text = result.fold({ plan.success() }, { it.message ?: "It didn't work. Check before you try again" })
            if (isCurrent(working)) show(text, result.isSuccess) else Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun show(text: String, success: Boolean) = go {
        step = if (success) Step.Done(text) else Step.Failed(text)
        if (success) {
            delay(1_500)
            host.close()
        }
    }

    private fun Plan.success() = when (this) {
        is Plan.Message -> if (BuildConfig.DEBUG) "Practice mode: nothing was sent" else "Sent through Beeper to ${person.nickname}"
        is Plan.Call -> if (BuildConfig.DEBUG) "Practice mode: nobody was called" else "Calling ${person.nickname}"
    }

    private suspend fun unlocked(reason: String): Boolean {
        if (!host.locked || host.unlock()) return true
        step = Step.Failed(reason, listOf(tryAgain()))
        return false
    }

    private suspend fun allowed(permission: String, refused: String): Boolean {
        if (host.has(permission)) return true
        if (!unlocked("Unlock the phone to allow what this needs")) return false
        if (host.allow(permission)) return true
        step = Step.Failed(refused, listOf(tryAgain(), Option("Open settings") { openSettings() }))
        return false
    }

    private fun tryAgain(): Option {
        val again = retry
        return Option("Try again") { again() }
    }

    private fun openSettings() = go {
        if (unlocked("Unlock the phone to open settings")) {
            host.openSettings()
            host.close()
        }
    }

    private companion object {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

private val Command.Message.spoken get() = (who as? Who.Named)?.spoken

private val Chat.app get() = Platform.of(protocol)?.label ?: protocol

private fun Chat.describe() =
    if (lastActivity <= 0) app else "$app, ${DateUtils.getRelativeTimeSpanString(lastActivity)}"

/** The first reading that names someone known, or else the first one. */
internal fun bestReading(
    texts: List<String>,
    isKnown: (String) -> Boolean,
    parse: (String) -> Command,
): Pair<String, Command> {
    val readings = texts.map { it to parse(it) }
    return readings.firstOrNull { (_, command) ->
        val who = when (command) {
            is Command.Message -> command.who
            is Command.Call -> command.who
            Command.Unknown -> null
        }
        who == Who.Last || who is Who.Named && isKnown(who.spoken)
    } ?: readings.first()
}

internal fun needsAi(command: Command) = when (command) {
    is Command.Message -> command.draft?.sure != true
    is Command.Call -> false
    Command.Unknown -> true
}

internal sealed interface Outcome {
    data class Run(val command: Command) : Outcome
    data class Explain(val text: String, val offerSettings: Boolean = false) : Outcome
}

/** [understood] is the AI's answer, or null when it wasn't needed or there is no key. */
internal fun settle(parsed: Command, understood: Result<Command>?): Outcome {
    val better = understood?.getOrNull()
    if (better is Command.Call || better is Command.Message && better.draft != null) return Outcome.Run(better)
    val problem = understood?.exceptionOrNull()?.message
    return when {
        parsed is Command.Unknown -> Outcome.Explain(problem ?: "Didn't get that. Try \"napisz do tomka że się spóźnię\" or \"call tomek\"")
        parsed is Command.Message && parsed.draft == null -> when {
            understood == null -> Outcome.Explain("Translating from English needs the AI key. Add it in settings, or say the message in Polish", offerSettings = true)
            else -> Outcome.Explain(problem ?: "Couldn't translate that. Say it another way, or in Polish")
        }
        else -> Outcome.Run(parsed)
    }
}

/** "Tomkowi" picked as "Tomek Nowak" is remembered as "Tomek", so that "Tomka" works next time too. */
private fun basicForm(spoken: String?, title: String) = spoken?.split(' ')?.joinToString(" ") { word ->
    title.split(' ').find { Names.matches(word, it) } ?: word
}

internal fun Person.withAlias(spoken: String?) =
    if (spoken == null || names.any { it.equals(spoken, ignoreCase = true) }) this else copy(aliases = aliases + spoken)

/** [person] with [chat] remembered, or a new person for an unknown name. An existing link to another chat stays. */
internal fun linked(person: Person?, spoken: String?, chat: Chat, people: List<Person>): Person {
    val name = basicForm(spoken, chat.title)
    val known = person ?: people.find { it.roomId == chat.roomId }?.withAlias(name)
        ?: Person(UUID.randomUUID().toString(), chat.title.ifBlank { spoken ?: "no name" }).withAlias(name)
    if (known.roomId != null) return known
    return known.copy(roomId = chat.roomId, chatTitle = chat.title, platform = Platform.of(chat.protocol))
}

/** The same for a phone number. */
internal fun numbered(person: Person?, spoken: String?, phone: Phone, people: List<Person>): Person {
    val name = basicForm(spoken, phone.contactName)
    val known = person ?: people.find { it.number == phone.number }?.withAlias(name)
        ?: Person(UUID.randomUUID().toString(), phone.contactName.ifBlank { spoken ?: "no name" }).withAlias(name)
    return known.copy(number = phone.number)
}
