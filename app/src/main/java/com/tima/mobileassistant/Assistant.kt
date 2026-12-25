package com.tima.mobileassistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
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

    data class Call(
        override val person: Person,
        val roomId: String,
        val platform: Platform,
        val chatTitle: String,
        /** Found out just before the countdown. */
        val route: CallRoute? = null,
    ) : Plan
}

/** Compared by identity: a tap only counts for the step it was made on. */
sealed class Step {
    /** With [message] only its text is being said again. */
    class Listening(val message: Plan.Message? = null) : Step()
    class Thinking : Step()
    class Pick(val title: String, val note: String, val options: List<Option>) : Step()
    class Confirm(val plan: Plan, val seconds: Int?) : Step() {
        /** Null: waits for a tap. */
        var secondsLeft by mutableStateOf(seconds)
    }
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
        /** False when no app takes it. */
        fun open(intent: Intent): Boolean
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

    /** Nothing is sent and no call button is pressed. */
    var test by mutableStateOf(true)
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
        test = prefs.testMode
    }

    fun begin() {
        stopped = false
        test = prefs.testMode
        CallService.cancel()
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
            if (!allowed(Manifest.permission.RECORD_AUDIO, "Can't hear you without the microphone. Allow it and try again")) return@go
            val names = io { prefs.people }.flatMap { it.names }
            speech.start(language, names, io { prefs.groqKey })
        }
    }

    fun switchLanguage(code: String) {
        language = code
        prefs.language = code
        listen()
    }

    fun sayAgain(from: Step.Confirm) {
        if (isCurrent(from) && from.plan is Plan.Message) dictate(from.plan)
    }

    /** Asks only for the text of a message. Always in Polish, like every message. */
    private fun dictate(plan: Plan.Message) {
        heard = ""
        go(Step.Listening(plan)) {
            if (allowed(Manifest.permission.RECORD_AUDIO, "Can't hear you without the microphone. Allow it and try again")) {
                speech.start("pl-PL", emptyList(), io { prefs.groqKey })
            }
        }
    }

    fun choose(from: Step, option: Option) {
        if (isCurrent(from)) option.action()
    }

    fun confirmNow(from: Step.Confirm) {
        if (isCurrent(from)) execute(from)
    }

    override fun onListening() { micReady = true }
    override fun onText(text: String) { heard = text }
    override fun onFinal(alternatives: List<String>) {
        val message = (step as? Step.Listening)?.message ?: return handle(alternatives)
        heard = alternatives.first()
        go { confirm(message.copy(text = MessageStyle.apply(heard)), sure = true) }
    }
    override fun onLevel(level: Float) { this.level = level }
    override fun onSpeechError(message: String) {
        val dictated = (step as? Step.Listening)?.message
        val again = dictated?.let { listOf(Option("Say the message again") { dictate(it) }) }
        go { step = Step.Failed(message, again.orEmpty()) }
    }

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
                if (!key.isNullOrBlank()) understood = io {
                    if (prefs.claudeSpent >= Claude.MONTHLY_LIMIT) Result.failure(Exception("This month's \$10 Claude limit is used up. It starts again on the 1st"))
                    else Claude.understand(key, text) { prefs.addClaudeCost(it) }
                }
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
        if (command !is Command.Contact) return
        val app = command.platform
        if (command is Command.Call && app != null && app !in Calls.PLATFORMS) {
            step = Step.Failed("${app.label} calls aren't supported. Messenger, Instagram and Telegram are")
            return
        }
        val people = io { prefs.people }
        when (val who = command.who) {
            Who.Last -> {
                val last = prefs.lastPersonId
                val person = people.find { it.id == last }
                if (person == null) askWho(command, people) else reach(command, person)
            }
            is Who.Named -> {
                val matches = Matching.people(who.spoken, people)
                if (matches.size > 1) {
                    step = Step.Pick("Which ${who.spoken}?", "", matches.map { personOption(command, it) })
                } else {
                    reach(command, matches.firstOrNull())
                }
            }
        }
    }

    /** [learn] is a so far unknown name that this person is from now on known by. */
    private fun personOption(command: Command.Contact, person: Person, learn: String? = null) =
        Option(person.nickname, person.platform?.label.orEmpty()) {
            go {
                val picked = person.withAlias(basicForm(learn, person.chatTitle.orEmpty()))
                if (picked != person) io { prefs.save(picked) }
                reach(command, picked)
            }
        }

    /** "Him" or "her" with nobody to refer to. */
    private suspend fun askWho(command: Command.Contact, people: List<Person>) {
        val saved = people.map { personOption(command, it) }
        val other = Option("Someone else") { go { pickChat(command, null, emptyList()) } }
        if (saved.isEmpty()) return pickChat(command, null, emptyList())
        if (unlocked("Unlock the phone to choose a person")) step = Step.Pick("Who do you mean?", "", saved + other)
    }

    /** Finds the chat to write to or call in. */
    private suspend fun reach(command: Command.Contact, saved: Person?) {
        var person = saved
        if (command is Command.Message && command.draft == null) return
        if (!Beeper.isInstalled(context)) {
            step = Step.Failed("Beeper isn't installed. Install it and sign in, then try again")
            return
        }
        val room = person?.roomId
        if (person != null && room != null && (command.platform == null || command.platform == person.platform)) {
            // Reconnecting an app in Beeper gives all its chats new ids. A saved chat that is gone is found again by name.
            val now = withTimeoutOrNull(5_000) { chats?.await() }?.getOrNull()
            if (now == null || now.any { it.roomId == room }) {
                return ready(command, person, room, person.platform, person.platform?.label ?: "Beeper", person.chatTitle ?: person.nickname)
            }
            person = person.copy(roomId = null, chatTitle = null)
        }
        val all = readChats()?.filter { command.canUse(it) } ?: return
        val spoken = command.spoken ?: person?.nickname ?: return pickChat(command, person, emptyList())
        val match = withContext(Dispatchers.Default) {
            Matching.chat(spoken, person, command.platform, all, System.currentTimeMillis())
        }
        when (match) {
            // While locked, only saved people can be reached. Guessing names must not reveal chats.
            is ChatMatch.Found -> if (person != null || unlocked("Unlock the phone to reach someone new")) {
                ready(command, linked(person, command.spoken, match.chat, io { prefs.people }), match.chat)
            }
            is ChatMatch.Unsure -> pickChat(command, person, match.options)
        }
    }

    private suspend fun ready(command: Command.Contact, person: Person, chat: Chat) =
        ready(command, person, chat.roomId, Platform.of(chat.protocol), chat.app, chat.title)

    private suspend fun ready(command: Command.Contact, person: Person, roomId: String, platform: Platform?, app: String, title: String) {
        when (command) {
            is Command.Message -> command.draft?.let { confirm(Plan.Message(person, roomId, app, title, MessageStyle.apply(it.text)), it.sure) }
            is Command.Call ->
                if (platform in Calls.PLATFORMS) call(Plan.Call(person, roomId, platform!!, title))
                else step = Step.Failed("$app calls aren't supported. Say which app, for example \"zadzwoń do ${person.nickname} na telegramie\"")
        }
    }

    private suspend fun call(plan: Plan.Call) {
        val app = plan.platform.label
        if (!Calls.isInstalled(context, plan.platform)) {
            step = Step.Failed("$app isn't installed on this phone")
            return
        }
        // The other apps can't be used over the lock screen.
        if (!unlocked("Unlock the phone to call in $app")) return
        val route = io { Calls.route(context, plan) }
        when {
            route == null -> step = Step.Failed(
                "Can't find ${plan.person.nickname} in $app. " +
                    if (plan.platform == Platform.TELEGRAM) "Beeper didn't say who it is in Telegram"
                    else "Open this person in settings, choose $app and add their username",
                listOf(Option("Open settings") { openSettings() }),
            )
            !CallService.ready -> step = Step.Failed(
                if (CallService.isOn(context)) "The calls service is still starting. Try again in a moment"
                else "To press the call button in $app, this app has to be on under Accessibility",
                listOf(tryAgain(), Option("Open settings") { openSettings() }),
            )
            else -> confirm(plan.copy(route = route), sure = true)
        }
    }

    private suspend fun pickChat(command: Command.Contact, person: Person?, likely: List<Chat>) {
        val all = readChats()?.filter { command.canUse(it) } ?: return
        if (!unlocked("Unlock the phone to choose from your chats")) return
        val app = command.platform
        val direct = all.filter { it.oneToOne && (app == null || app.matches(it.protocol)) }
        val others = direct.filter { chat -> likely.none { it.roomId == chat.roomId } }.sortedByDescending { it.lastActivity }
        fun options(chats: List<Chat>) = chats.map { chat ->
            Option(chat.title.ifBlank { "(no name)" }, chat.describe()) {
                go {
                    val chosen = linked(person, command.spoken, chat, io { prefs.people })
                    io { prefs.save(chosen) }
                    ready(command, chosen, chat)
                }
            }
        }
        val people = if (person == null) io { prefs.people }.map { personOption(command, it, learn = command.spoken) } else emptyList()
        val options = options(likely) + people + options(others)
        if (options.isEmpty()) {
            step = Step.Failed("No direct chats${app?.let { " on ${it.label}" }.orEmpty()} found in Beeper. Open Beeper and check that the app is connected")
            return
        }
        val name = person?.nickname ?: command.spoken
        val title = when {
            name == null -> "Who do you mean?"
            likely.isEmpty() -> "Can't find a chat with $name"
            else -> "Not sure which $name"
        }
        val remembered = if (person?.roomId == null) " Your choice will be remembered." else ""
        step = Step.Pick(title, (if (command is Command.Call) "Nobody is called yet." else "Nothing is sent yet.") + remembered, options)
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

    /** [sure] starts the countdown. Otherwise nothing happens without a tap. */
    private suspend fun confirm(plan: Plan, sure: Boolean) {
        if (plan is Plan.Message && plan.text.isBlank()) {
            dictate(plan)
            return
        }
        if (plan is Plan.Message && plan.text != plan.person.signed(plan.text)) return confirm(plan.copy(text = plan.person.signed(plan.text)), sure)
        // Asked for now, so that no dialog interrupts the countdown.
        if (plan is Plan.Message && !allowed(Beeper.SEND, "Can't send without access to Beeper. Allow it and try again")) return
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
        // Also when it fails: "her" must never mean the person before this one.
        prefs.lastPersonId = from.plan.person.id
        when (val plan = from.plan) {
            is Plan.Message -> send(plan)
            is Plan.Call -> place(plan)
        }
    }

    /** Hands over to the other app. What happens there is up to it or to [CallService]. */
    private fun place(plan: Plan.Call) {
        val app = plan.platform.label
        step = Step.Working("Opening $app…")
        job?.cancel()
        val links = plan.route?.links.orEmpty()
        val opened = links.indices.any { i -> host.open(links[i]) && CallService.press(plan, links.drop(i), test) }
        if (!opened) return show("$app couldn't be opened. Nobody was called", false)
        appScope.launch { io { runCatching { prefs.save(plan.person) } } }
        host.close()
    }

    private fun send(plan: Plan.Message) {
        val working = Step.Working(if (test) "Testing…" else "Sending…")
        step = working
        job?.cancel()
        val app = context.applicationContext
        val test = test
        // Not tied to the screen: closing it must not lose track of a message on its way.
        appScope.launch {
            val result = io {
                val result = Beeper.send(app, plan.roomId, plan.text, test)
                // Failing to remember the person must not look like a failed message.
                if (result.isSuccess) runCatching { prefs.save(plan.person) }
                result
            }
            val text = result.fold({ if (test) "Test: everything worked, nothing was sent" else "Sent through Beeper to ${plan.person.nickname}" }, { it.message ?: "It didn't work. Check before you try again" })
            if (isCurrent(working)) show(text, result.isSuccess) else CallService.say(app, text)
        }
    }

    private fun show(text: String, success: Boolean) = go {
        step = if (success) Step.Done(text) else Step.Failed(text)
        if (success) {
            delay(1_500)
            host.close()
        }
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

private val Command.Contact.spoken get() = (who as? Who.Named)?.spoken

/** Calls only work in some apps, so chats in the others are no answer to "who". */
private fun Command.Contact.canUse(chat: Chat) = this !is Command.Call || Platform.of(chat.protocol) in Calls.PLATFORMS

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
        val who = (command as? Command.Contact)?.who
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
