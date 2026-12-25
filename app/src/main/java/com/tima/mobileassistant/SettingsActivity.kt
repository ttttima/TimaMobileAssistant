package com.tima.mobileassistant

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.tima.mobileassistant.update.UpdateBanner
import com.tima.mobileassistant.update.UpdateSettings
import com.tima.mobileassistant.update.UpdateState
import com.tima.mobileassistant.update.Updater
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A key kept encrypted in [Prefs]. Reading and writing it is slow, so both happen off the main thread. */
private class SavedKey(private val read: () -> String?, private val write: (String?) -> Unit) {
    /** Null until known. */
    var saved by mutableStateOf<Boolean?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    fun load() = thread {
        val known = read() != null
        Handler(Looper.getMainLooper()).post { saved = known }
    }

    fun change(key: String?) {
        busy = true
        error = null
        thread {
            val worked = runCatching {
                write(key)
                read() == key
            }.getOrDefault(false)
            Handler(Looper.getMainLooper()).post {
                busy = false
                if (worked) saved = key != null
                else error = if (key != null) "The key couldn't be saved. Try again." else "The key couldn't be removed. Try again."
            }
        }
    }
}

/** The person being edited, with other names still as typed. */
private data class PersonForm(
    val id: String,
    val nickname: String = "",
    val aliases: String = "",
    val platform: Platform? = null,
    val roomId: String? = null,
    val chatTitle: String? = null,
    val handle: String = "",
    val bot: Boolean = false,
) {
    constructor(person: Person) : this(
        person.id, person.nickname, person.aliases.joinToString(", "),
        person.platform, person.roomId, person.chatTitle, person.handle.orEmpty(), person.bot,
    )

    /** Keeps what the assistant learned about this person while the form, opened as [before], was open. */
    fun over(before: PersonForm, stored: PersonForm) = copy(
        nickname = if (nickname == before.nickname) stored.nickname else nickname,
        aliases = if (aliases == before.aliases) stored.aliases else aliases,
        handle = if (handle == before.handle && platform == before.platform) stored.handle else handle,
        bot = if (bot == before.bot) stored.bot else bot,
    ).let {
        if (platform != before.platform || roomId != before.roomId || chatTitle != before.chatTitle) it
        else it.copy(platform = stored.platform, roomId = stored.roomId, chatTitle = stored.chatTitle)
    }

    fun toPerson() = Person(
        id = id,
        nickname = nickname.trim(),
        aliases = aliases.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        platform = platform,
        roomId = roomId,
        chatTitle = chatTitle,
        handle = Calls.cleanHandle(handle),
        bot = bot,
    )
}

private val FormSaver = listSaver<PersonForm?, String?>(
    save = { form ->
        if (form == null) emptyList()
        else with(form) { listOf(id, nickname, aliases, platform?.name, roomId, chatTitle, handle, bot.toString()) }
    },
    restore = {
        PersonForm(it[0]!!, it[1]!!, it[2]!!, it[3]?.let(Platform::valueOf), it[4], it[5], it[6]!!, it.getOrNull(7) == "true")
    },
)

class SettingsActivity : ComponentActivity() {
    private data class State(
        val isAssistant: Boolean = false,
        val hasMic: Boolean = false,
        val beeperInstalled: Boolean = false,
        val hasBeeper: Boolean = false,
        val hasCalls: Boolean = false,
        val test: Boolean = true,
        val people: List<Person> = emptyList(),
        val language: String = "",
        val services: List<SpeechService> = emptyList(),
        val service: SpeechService? = null,
        val countdown: Int = 1,
        val look: Look = Look.STAR,
    ) {
        val ready get() = isAssistant && hasMic && hasBeeper && hasCalls
    }

    private var state by mutableStateOf(State())
    /** Null until known. */
    private val claudeKey = SavedKey({ prefs.apiKey }, { prefs.apiKey = it })
    private val groqKey = SavedKey({ prefs.groqKey }, { prefs.groqKey = it })
    private lateinit var prefs: Prefs
    private var askedAt = 0L

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            refresh()
            val denied = results.filterValues { !it }.keys
            // Android doesn't say whether it showed a dialog, but nobody answers one this fast.
            val noDialog = SystemClock.elapsedRealtime() - askedAt < 700
            if (denied.isNotEmpty() && noDialog && denied.none { shouldShowRequestPermissionRationale(it) }) {
                Toast.makeText(this, "Tap Permissions and allow it there", Toast.LENGTH_LONG).show()
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        prefs = Prefs(this)
        claudeKey.load()
        groqKey.load()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screens() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        state = State(
            isAssistant = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT),
            hasMic = has(Manifest.permission.RECORD_AUDIO),
            beeperInstalled = Beeper.isInstalled(this),
            hasBeeper = Beeper.isInstalled(this) && has(Beeper.READ) && has(Beeper.SEND),
            hasCalls = CallService.isOn(this),
            test = prefs.testMode,
            people = prefs.people,
            language = prefs.language,
            services = speechServices(this),
            service = chosenSpeechService(this),
            countdown = prefs.countdownSeconds.coerceIn(1, 10),
            look = prefs.look,
        )
    }

    private fun ask(vararg permissions: String) {
        askedAt = SystemClock.elapsedRealtime()
        askPermissions.launch(permissions.filterNot(::has).toTypedArray())
    }

    private fun open(vararg intents: Intent) {
        for (intent in intents) {
            try {
                return startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                // Try the next, more general page.
            }
        }
    }

    private fun delete(id: String) {
        prefs.delete(id)
        refresh()
    }

    @Composable
    private fun Screens() {
        var form by rememberSaveable(stateSaver = FormSaver) { mutableStateOf<PersonForm?>(null) }
        var opened by rememberSaveable(stateSaver = FormSaver) { mutableStateOf<PersonForm?>(null) }
        var choosingChat by rememberSaveable { mutableStateOf(false) }
        val current = form
        // Kept here so that a screen is where it was after its sub screen closes.
        val homeScroll = rememberScrollState()
        val editorScroll = key(current?.id) { rememberScrollState() }

        BackHandler(enabled = current != null) {
            if (choosingChat) choosingChat = false else form = null
        }
        when {
            current == null -> Home(homeScroll) {
                form = it
                opened = it
            }
            choosingChat -> ChatPicker(
                form = current,
                onBack = { choosingChat = false },
                onChoose = { chat ->
                    form = current.copy(
                        // An app Beeper names in an unknown way keeps the one chosen above.
                        platform = Platform.of(chat.protocol) ?: current.platform,
                        roomId = chat.roomId,
                        chatTitle = chat.title,
                        handle = current.handle.takeIf { (Platform.of(chat.protocol) ?: current.platform) == current.platform }.orEmpty(),
                    )
                    choosingChat = false
                },
            )
            else -> PersonEditor(
                form = current,
                scroll = editorScroll,
                others = state.people.filter { it.id != current.id },
                isNew = state.people.none { it.id == current.id },
                update = { change -> form = form?.change() },
                onChooseChat = { choosingChat = true },
                onSave = {
                    val stored = prefs.people.find { it.id == current.id }?.let(::PersonForm)
                    prefs.save((if (stored == null) current else current.over(opened ?: current, stored)).toPerson())
                    refresh()
                    form = null
                },
                onDelete = {
                    delete(current.id)
                    form = null
                },
                onCancel = { form = null },
            )
        }
    }

    @Composable
    private fun Home(scroll: ScrollState, onEdit: (PersonForm) -> Unit) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(scroll).padding(vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Title("Settings")
            }
            // A practice build has no version of its own to compare.
            if (!BuildConfig.DEBUG) {
                UpdateBanner(Modifier.padding(horizontal = 16.dp))
                val update by Updater.get(this@SettingsActivity).state.collectAsStateWithLifecycle()
                // "Check for updates" is at the bottom and its find appears up here.
                LaunchedEffect(update is UpdateState.Available) { if (update is UpdateState.Available) scroll.animateScrollTo(0) }
            }
            Mode()
            if (!state.ready) Setup()
            People(onEdit)
            Language()
            Looks()
            Countdown()
            KeySection(
                "Groq key for speech",
                "Free. Whisper on Groq writes down what you say much better than the phone does. Your voice is then sent to " +
                    "Groq. Make a key at console.groq.com. Without one, the phone's own speech service is used.",
                groqKey,
            )
            KeySection(
                "Claude API key",
                "Used only for commands the simple rules can't handle. Those are then sent to Anthropic. The key is stored " +
                    "encrypted on this phone. This month: \$${"%.2f".format(java.util.Locale.US, prefs.claudeSpent)} of the \$10 limit.",
                claudeKey,
            )
            if (!BuildConfig.DEBUG) Section("Updates") { UpdateSettings(Modifier.padding(horizontal = 8.dp)) }
        }
    }

    @Composable
    private fun Mode() = Section("Mode") {
        Column(Modifier.selectableGroup()) {
            Choice("Test", "Does everything, but doesn't send the message or press call", selected = state.test) { setTest(true) }
            if (!BuildConfig.DEBUG) Choice("Real", "Sends messages and starts calls", selected = !state.test) { setTest(false) }
        }
        if (BuildConfig.DEBUG) Quiet("This is a practice build, so it always stays on Test.")
    }

    private fun setTest(on: Boolean) {
        prefs.testMode = on
        state = state.copy(test = on)
    }

    @Composable
    private fun Setup() = Section("Finish setup") {
        if (!state.isAssistant) {
            Step("Make this app the digital assistant, so the Side button can open it.", "Choose assistant") {
                open(
                    Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
                    Intent(Settings.ACTION_SETTINGS),
                )
            }
        }
        Quiet("Side button: search phone settings for \"Side button\" and set press and hold to the digital assistant.")
        if (!state.hasMic) {
            Step("Allow the microphone, so the app can hear you.", "Allow microphone") {
                ask(Manifest.permission.RECORD_AUDIO)
            }
        }
        if (!state.beeperInstalled) {
            Step("Install Beeper and sign in. Messages are sent through it.", "Get Beeper") {
                open(
                    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Beeper.PACKAGE}")),
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${Beeper.PACKAGE}")),
                )
            }
        } else if (!state.hasBeeper) {
            Step("Allow Beeper access, so the app can find chats and send messages.", "Allow Beeper") {
                ask(Beeper.READ, Beeper.SEND)
            }
        }
        if (!state.hasCalls) {
            Step(
                "Turn on TimaMobileAssistant under Accessibility, so it can press the call button in Messenger, Instagram and Telegram. " +
                    "If Android blocks it, open App info, tap the three dots and Allow restricted settings.",
                "Open Accessibility",
            ) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            TextButton(
                { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) },
                Modifier.padding(horizontal = 12.dp),
            ) { Text("App info") }
        }
    }

    @Composable
    private fun People(onEdit: (PersonForm) -> Unit) = Section("People") {
        if (state.people.isEmpty()) Quiet("Nobody yet. Add the people you message or call most.")
        Column {
            state.people.forEach { person ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f)
                        .clickable(onClickLabel = "Edit", role = Role.Button) { onEdit(PersonForm(person)) }
                        .heightIn(min = 48.dp)
                        .padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(person.nickname, style = MaterialTheme.typography.bodyLarge)
                    val ways = listOfNotNull(
                        person.platform?.label,
                        person.chatTitle?.takeIf { it.isNotBlank() },
                        person.handle?.let { "@$it" },
                    )
                    Small(if (ways.isEmpty()) "No chat chosen" else ways.joinToString(", "))
                }
                // Tapping the robot turns 🤖 at the end of this person's messages on or off.
                Text(
                    BOT,
                    Modifier
                        .padding(end = 12.dp)
                        .clip(CircleShape)
                        .toggleable(person.bot, role = Role.Switch) { on ->
                            prefs.people.find { it.id == person.id }?.let { prefs.save(it.copy(bot = on)) }
                            refresh()
                        }
                        .semantics { contentDescription = "Add a robot to messages to ${person.nickname}" }
                        .padding(12.dp)
                        .alpha(if (person.bot) 1f else 0.25f),
                    fontSize = 22.sp,
                )
                }
            }
            if (state.people.isNotEmpty()) Quiet("Tap $BOT next to someone to end every message to them with $BOT.")
        }
        OutlinedButton(
            onClick = { onEdit(PersonForm(UUID.randomUUID().toString())) },
            Modifier.padding(horizontal = 24.dp),
        ) { Text("Add person") }
    }

    @Composable
    private fun Language() = Section("Language") {
        var showServices by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.selectableGroup()) {
            LANGUAGES.forEach { (code, name) ->
                Choice(name, selected = code == state.language) {
                    prefs.language = code
                    state = state.copy(language = code)
                }
            }
        }
        val service = state.service
        if (service == null) {
            Quiet("No speech service found. Install Speech Services by Google to talk to the app.")
        } else if (state.services.size > 1) {
            Column {
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { showServices = !showServices }
                        .semantics { stateDescription = if (showServices) "Expanded" else "Collapsed" }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Small("Speech service: ${service.label}")
                    Small(if (showServices) "Tap to hide the list" else "Speech not working? Tap to try another one")
                }
                if (showServices) Column(Modifier.selectableGroup()) {
                    state.services.forEach {
                        // Two services can share a label, the class name tells them apart.
                        Choice(it.label, it.component.className.substringAfterLast('.'), selected = it == service) {
                            prefs.speechService = it.component.flattenToString()
                            state = state.copy(service = it)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Looks() = Section("While listening") {
        Column(Modifier.selectableGroup()) {
            Look.entries.forEach { look ->
                val (label, detail) = when (look) {
                    Look.STAR -> "Star" to "A pearl star over a blurred screen"
                    Look.GLOW -> "Glow" to "Colored light around the screen edges"
                }
                Choice(label, detail, selected = look == state.look) {
                    prefs.look = look
                    state = state.copy(look = look)
                }
            }
        }
    }

    @Composable
    private fun Countdown() = Section("Countdown") {
        val label = if (state.countdown == 1) "1 second" else "${state.countdown} seconds"
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text("$label to cancel before a message is sent or a call starts")
            Slider(
                value = state.countdown.toFloat(),
                onValueChange = {
                    val seconds = it.roundToInt()
                    if (seconds != state.countdown) {
                        prefs.countdownSeconds = seconds
                        state = state.copy(countdown = seconds)
                    }
                },
                valueRange = 1f..10f,
                steps = 8,
                modifier = Modifier.semantics {
                    contentDescription = "Countdown"
                    stateDescription = label
                },
            )
        }
    }

    @Composable
    private fun KeySection(title: String, about: String, key: SavedKey) = Section(title) {
        // Not saveable on purpose: saved state would hand the unencrypted key to the system.
        var typed by remember { mutableStateOf("") }
        Quiet(about)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (key.saved) {
                null -> Unit
                true -> Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Key saved")
                    TextButton(onClick = { key.change(null) }, enabled = !key.busy) { Text("Remove") }
                }
                false -> {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                    )
                    Button(onClick = { key.change(typed.trim()) }, enabled = typed.isNotBlank() && !key.busy) {
                        Text(if (key.busy) "Saving…" else "Save")
                    }
                }
            }
            key.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        // Forget the typed key once it is stored.
        if (key.saved == true && typed.isNotEmpty()) typed = ""
    }
}

@Composable
private fun PersonEditor(
    form: PersonForm,
    scroll: ScrollState,
    others: List<Person>,
    isNew: Boolean,
    update: (PersonForm.() -> PersonForm) -> Unit,
    onChooseChat: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val duplicate = remember(form.nickname, form.aliases, others) {
        val taken = others.flatMap { it.names }.map(Names::normalize).toSet()
        form.toPerson().names.find { it.isNotEmpty() && Names.normalize(it) in taken }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(scroll).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Title(if (isNew) "Add person" else "Edit person")
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = form.nickname,
                onValueChange = { update { copy(nickname = it) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nickname") },
                supportingText = { Text("Basic form, like Marek. Endings like Markowi work by themselves.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = form.aliases,
                onValueChange = { update { copy(aliases = it) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Other names") },
                supportingText = { Text("Other nicknames, or how speech mishears the name. Put commas between them.") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                singleLine = true,
            )
            if (duplicate != null) {
                Text(
                    "Someone else already has the name $duplicate. Use a different one, so the app knows who you mean.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading("App")
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Platform.entries.forEach { platform ->
                    val selected = platform == form.platform
                    FilterChip(
                        selected = selected,
                        // A chat belongs to one app, so it goes when the app changes.
                        onClick = { update { copy(platform = platform.takeUnless { selected }, roomId = null, chatTitle = null, handle = "") } },
                        label = { Text(platform.label) },
                    )
                }
            }
        }

        Picked(
            title = "Beeper chat",
            value = form.roomId?.let { form.chatTitle.orEmpty().ifBlank { "Chat without a name" } },
            choose = "Choose chat",
            onChoose = onChooseChat,
            onClear = { update { copy(roomId = null, chatTitle = null) } },
        )
        if (form.platform == Platform.INSTAGRAM || form.platform == Platform.MESSENGER) {
            OutlinedTextField(
                value = form.handle,
                onValueChange = { update { copy(handle = it) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("${form.platform.label} username") },
                supportingText = {
                    Text(
                        if (form.platform == Platform.INSTAGRAM) "Needed for calls. The name after @ on their profile."
                        else "Only needed if calls can't find the chat. The last part of their m.me or profile link."
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (form.nickname.isBlank()) Small("Enter a nickname to save.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave, enabled = form.nickname.isNotBlank()) { Text("Save") }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            if (!isNew) {
                TextButton(onClick = { confirmDelete = true }) {
                    Text("Delete person", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this person?") },
            text = { Text("Only this app forgets them. The chat and the contact stay.") },
            confirmButton = {
                TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChatPicker(form: PersonForm, onBack: () -> Unit, onChoose: (Chat) -> Unit) {
    val context = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val loaded by produceState<Result<List<Chat>>?>(null, attempt) {
        value = null
        value = withContext(Dispatchers.IO) {
            Beeper.chats(context, limit = 500).mapCatching { chatsFor(form, it) }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 24.dp)) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Title("Choose chat")
                TextButton(onClick = onBack) { Text("Cancel") }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                label = { Text("Search") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            )
        }
        val result = loaded
        if (result == null) {
            CircularProgressIndicator(
                Modifier.align(Alignment.CenterHorizontally).padding(24.dp)
                    .semantics { contentDescription = "Loading chats" }
            )
        } else {
            result.fold(
                onSuccess = { chats ->
                    val shown = remember(chats, search) {
                        val wanted = Names.normalize(search)
                        chats.filter { wanted in Names.normalize(it.title) }
                    }
                    if (shown.isEmpty()) {
                        val app = form.platform?.let { it.label + " " }.orEmpty()
                        Text(
                            if (chats.isEmpty()) "No direct ${app}chats found in Beeper. Check that the app is connected there."
                            else "No chat with that name. Try a shorter search.",
                            Modifier.padding(24.dp),
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(shown, key = { it.roomId }) { chat ->
                                ChatRow(chat, selected = chat.roomId == form.roomId) { onChoose(chat) }
                            }
                        }
                    }
                },
                onFailure = {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Chats couldn't be loaded. ${it.message.orEmpty()}")
                        OutlinedButton(onClick = { attempt++ }) { Text("Try again") }
                    }
                },
            )
        }
    }
}

@Composable
private fun ChatRow(chat: Chat, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            chat.title.ifBlank { "Chat without a name" },
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        val time = if (chat.lastActivity > 0) DateUtils.getRelativeTimeSpanString(chat.lastActivity) else null
        Small(listOfNotNull(Platform.of(chat.protocol)?.label ?: chat.protocol.ifBlank { null }, time).joinToString(", "))
    }
}

/** Direct chats in the person's app, those that fit the person's names first, then the newest. */
private fun chatsFor(form: PersonForm, all: List<Chat>): List<Chat> {
    val chats = all.filter { chat ->
        val platform = Platform.of(chat.protocol)
        // Chats from apps Beeper names in an unknown way are shown too, so they can still be chosen.
        chat.oneToOne && (platform == null || form.platform == null || form.platform == platform)
    }.sortedByDescending { it.lastActivity }
    val names = form.toPerson().names.filter { it.isNotEmpty() }
    val best = names.flatMap { name ->
        when (val match = Matching.chat(name, null, form.platform, chats, System.currentTimeMillis())) {
            is ChatMatch.Found -> listOf(match.chat)
            is ChatMatch.Unsure -> match.options
        }
    }
    val similar = chats.filter { chat -> names.any { Names.matchesTitle(it, chat.title) } }
    return (best + similar + chats).distinctBy { it.roomId }
}

@Composable
private fun Title(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
private fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Explanation inside a [Section]. */
@Composable
private fun Quiet(text: String) = Text(
    text,
    Modifier.padding(horizontal = 24.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Children pad themselves by 24dp, so that tappable rows reach the edges of the tray. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(title, Modifier.padding(horizontal = 24.dp))
            content()
        }
    }
}

@Composable
private fun Step(text: String, button: String, onClick: () -> Unit) {
    Column(
        Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text)
        Button(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun Choice(label: String, detail: String? = null, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Column {
            Text(label)
            if (detail != null) Small(detail)
        }
    }
}

/** Something chosen elsewhere. */
@Composable
private fun Picked(
    title: String,
    value: String?,
    choose: String,
    onChoose: () -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(title)
        if (value == null) Small("Not chosen") else Text(value)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onChoose) { Text(choose) }
            if (value != null) {
                TextButton(onClick = onClear, Modifier.semantics { contentDescription = "Clear $title" }) { Text("Clear") }
            }
        }
    }
}
