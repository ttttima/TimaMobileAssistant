package com.tima.mobileassistant

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** What the side button opens. The flow itself is in [Assistant]. */
class AssistActivity : ComponentActivity(), Assistant.Host {
    private lateinit var assistant: Assistant
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }

    /** Set while a permission dialog, the contact picker or the unlock screen may cover this one. */
    private var away: Any? = null
    private var openedAgain = false
    private var look by mutableStateOf(Look.STAR)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        assistant = Assistant(this, this)
        look = Prefs(this).look
        setContent { AppTheme { Overlay(assistant, look, ::close) } }
        assistant.begin()
    }

    /** The side button was held again while this was already open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openedAgain = true
    }

    override fun onResume() {
        super.onResume()
        assistant.inFront = true
        // Only now, because a dialog closed by the button still has to report back first.
        if (openedAgain) {
            look = Prefs(this).look
            assistant.begin()
        }
        openedAgain = false
    }

    override fun onPause() {
        assistant.inFront = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (away == null && !isChangingConfigurations) finish()
    }

    /** Every way of closing ends here. onStop alone can come too late to stop the countdown. */
    override fun finish() {
        assistant.stop()
        super.finish()
    }

    override fun onDestroy() {
        assistant.destroy()
        super.onDestroy()
    }

    override val locked get() = keyguard.isKeyguardLocked

    override suspend fun unlock(): Boolean = whileAway { answer ->
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { answer.complete(true) }
            override fun onDismissCancelled() { answer.complete(false) }
            override fun onDismissError() { answer.complete(false) }
        })
    }

    override fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override suspend fun allow(permission: String) = ask(ActivityResultContracts.RequestPermission(), permission)

    override suspend fun pickNumber(): Phone? {
        val pick = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        val result = try {
            ask(ActivityResultContracts.StartActivityForResult(), pick)
        } catch (_: ActivityNotFoundException) {
            return null
        }
        val uri = result.data?.data ?: return null
        return withContext(Dispatchers.IO) { runCatching { readPhone(uri) }.getOrNull() }
    }

    private fun readPhone(uri: Uri): Phone? {
        val columns = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        return contentResolver.query(uri, columns, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(1)?.let { number -> Phone(it.getString(0).orEmpty(), number, "") } else null
        }
    }

    override fun openApp(packageName: String): Boolean {
        startActivity(packageManager.getLaunchIntentForPackage(packageName) ?: return false)
        return true
    }

    override fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun close() = finish()

    private suspend fun <I, O> ask(contract: ActivityResultContract<I, O>, input: I): O {
        var launcher: ActivityResultLauncher<I>? = null
        try {
            return whileAway { answer ->
                // A new key each time, so an answer to an abandoned question can't reach this one.
                launcher = activityResultRegistry.register("ask${UUID.randomUUID()}", contract) { answer.complete(it) }
                launcher?.launch(input)
            }
        } finally {
            launcher?.unregister()
        }
    }

    private suspend fun <T> whileAway(start: (CompletableDeferred<T>) -> Unit): T {
        val answer = CompletableDeferred<T>()
        away = answer
        try {
            start(answer)
            return answer.await()
        } finally {
            if (away === answer) away = null
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, AssistActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

@Composable
private fun AssistActivity.Overlay(assistant: Assistant, look: Look, close: () -> Unit) {
    // Starts hidden, so that the star or glow also fades in when the screen opens.
    val shown = remember { MutableTransitionState(false) }
    var cardTop by remember { mutableFloatStateOf(0f) }
    // Without this, a back swipe closes only after its animation, and the countdown could finish first.
    BackHandler { close() }
    shown.targetState = when (assistant.step) {
        is Step.Listening -> true
        // The star waits for the answer, unless it had already left.
        is Step.Thinking -> look == Look.STAR && shown.targetState
        else -> false
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }) {
        Frost(window, look == Look.STAR && shown.targetState, Modifier.fillMaxSize())
        AnimatedVisibility(shown, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
            when (look) {
                Look.GLOW -> Aura({ assistant.level }, Modifier.fillMaxSize())
                Look.STAR -> Star(
                    level = { assistant.level },
                    listening = { assistant.micReady },
                    floor = { cardTop },
                    modifier = Modifier.fillMaxSize().animateEnterExit(
                        enter = scaleIn(tween(420, easing = LinearOutSlowInEasing), initialScale = 0.82f),
                        exit = scaleOut(tween(200), targetScale = 0.94f),
                    ),
                )
            }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                // Swallows taps so that only a tap outside the card closes it.
                Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth()
                    .onGloballyPositioned { cardTop = it.positionInRoot().y }
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = MaterialTheme.shapes.extraLarge,
                // Lighter than the background, so the card stands out over dark apps too.
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val step = assistant.step
                    key(step) { StepContent(step, assistant, close) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.StepContent(step: Step, assistant: Assistant, close: () -> Unit) {
    when (step) {
        is Step.Listening -> {
            Title(if (assistant.micReady) "Listening" else "Starting…")
            Body(assistant.heard.ifEmpty { "Say who and what" }, dim = assistant.heard.isEmpty())
            StartOver(assistant, speak = false)
        }
        is Step.Typing -> {
            Title("Type a command")
            Field(step.text, "napisz do tomka że…", "Send") { assistant.submit(step, it) }
            StartOver(assistant, type = false)
        }
        is Step.Thinking -> {
            Busy("One moment…")
            if (assistant.heard.isNotEmpty()) Body(assistant.heard, dim = true)
        }
        is Step.Pick -> {
            Title(step.title)
            if (step.note.isNotEmpty()) Text(step.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp)) {
                items(step.options) { option -> Choice(option) { assistant.choose(step, option) } }
            }
            StartOver(assistant)
        }
        is Step.Confirm -> Confirm(step, assistant, close)
        is Step.Edit -> {
            Title("Message to ${step.plan.person.nickname}")
            Field(step.plan.text, "What should it say?", "Done") { assistant.finishEdit(step, it) }
            Quiet("Cancel", close)
        }
        is Step.Working -> Busy(step.text)
        is Step.Done -> Title(step.text)
        is Step.Failed -> {
            Body(step.text)
            if (step.options.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    step.options.forEach { option ->
                        FilledTonalButton({ assistant.choose(step, option) }, Modifier.heightIn(min = 48.dp)) { Text(option.label) }
                    }
                }
            }
            StartOver(assistant)
        }
    }
}

@Composable
private fun ColumnScope.Confirm(step: Step.Confirm, assistant: Assistant, close: () -> Unit) {
    val left = step.secondsLeft
    when (val plan = step.plan) {
        is Plan.Message -> {
            Title("To ${plan.person.nickname}")
            Text("${plan.app}, ${plan.chatTitle}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Body(plan.text)
            Text(
                if (left == null) "Check the text, then tap Send" else "Sending in $left s",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is Plan.Call -> {
            Title("Calling ${plan.person.nickname}")
            Text(
                if (left == null) plan.number else "${plan.number}, in $left s",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ assistant.confirmNow(step) }, Modifier.heightIn(min = 48.dp)) {
            Text(if (step.plan is Plan.Message) "Send" else "Call now")
        }
        if (step.plan is Plan.Message) Quiet("Edit") { assistant.edit(step) }
        Quiet("Cancel", close)
    }
}

@Composable
private fun StartOver(assistant: Assistant, speak: Boolean = true, type: Boolean = true) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (speak) Quiet("Speak again") { assistant.listen() }
        if (type) Quiet("Type") { assistant.type() }
        LANGUAGES.forEach { (code, name) ->
            val chosen = code == assistant.language
            TextButton(
                onClick = { if (!chosen) assistant.switchLanguage(code) },
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = "Speak $name"
                    selected = chosen
                },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    code.take(2).uppercase(),
                    color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Field(initial: String, hint: String, button: String, onDone: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        // A hardware Enter would otherwise only add a line.
        modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
            val enter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed
            if (enter && event.type == KeyEventType.KeyDown && value.text.isNotBlank()) onDone(value.text)
            enter
        },
        placeholder = { Text(hint) },
        maxLines = 5,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            imeAction = if (button == "Send") ImeAction.Send else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions { onDone(value.text) },
    )
    Button({ onDone(value.text) }, Modifier.heightIn(min = 48.dp), enabled = value.text.isNotBlank()) { Text(button) }
}

@Composable
private fun Choice(option: Option, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(option.label, style = MaterialTheme.typography.bodyLarge)
        if (option.detail.isNotEmpty()) {
            Text(option.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleLarge)

/** Long texts scroll, so that the buttons below always stay on screen. */
@Composable
private fun ColumnScope.Body(text: String, dim: Boolean = false) = Text(
    text,
    Modifier.weight(1f, fill = false).heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun Busy(text: String) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Quiet(label: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }
