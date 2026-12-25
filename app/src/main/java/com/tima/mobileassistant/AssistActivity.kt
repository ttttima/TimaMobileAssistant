package com.tima.mobileassistant

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

/** What the side button opens. The flow itself is in [Assistant]. */
class AssistActivity : ComponentActivity(), Assistant.Host {
    private lateinit var assistant: Assistant
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }

    /** Set while a permission dialog or the unlock screen may cover this one. */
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

    override fun onStart() {
        super.onStart()
        // Over the lock screen Android may never resume this screen, though it is on show.
        if (keyguard.isKeyguardLocked) assistant.inFront = true
    }

    override fun onPause() {
        // Over the lock screen Android pauses this screen while it is still on show, so only a dialog of ours stops the countdown.
        assistant.inFront = keyguard.isKeyguardLocked && away == null && !isFinishing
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

    override fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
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
    val talking = remember { mutableStateOf(true) }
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
                shape = RoundedCornerShape(32.dp),
                // Lighter than the background, so the card stands out over dark apps too.
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            ) {
                Column(
                    Modifier.animateContentSize(tween(320, easing = FastOutSlowInEasing)).padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val step = assistant.step
                    if (assistant.test) TestMark()
                    // Outside of the step, so that the words stay in place when listening ends.
                    talking.value = step is Step.Listening || step is Step.Thinking && talking.value
                    if (talking.value) {
                        Transcript(assistant.heard, if ((step as? Step.Listening)?.message != null) "Say the message" else "Say who and what")
                    }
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
            val message = step.message
            if (message == null) Languages(assistant)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Small("for ${message.person.nickname}")
                Quiet("Cancel", close)
            }
        }
        is Step.Thinking -> Busy("One moment")
        is Step.Pick -> {
            Title(step.title)
            if (step.note.isNotEmpty()) Text(step.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp)) {
                items(step.options) { option -> Choice(option) { assistant.choose(step, option) } }
            }
            StartOver(assistant)
        }
        is Step.Confirm -> Confirm(step, assistant, close)
        is Step.Working -> Busy(step.text)
        is Step.Done -> Text(step.text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        is Step.Failed -> {
            Body(step.text, center = true)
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
    val plan = step.plan
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title(plan.person.nickname)
        Small(
            when (plan) {
                is Plan.Message -> listOf(plan.app, plan.chatTitle).distinct().joinToString(" · ")
                is Plan.Call -> "Call in ${plan.platform.label}"
            }
        )
    }
    if (plan is Plan.Message) Body(plan.text, center = true)
    val total = step.seconds
    if (total == null) Small(if (plan is Plan.Message) "Check the text, then tap Send" else "Tap to call")
    else Countdown(step.secondsLeft ?: 0, total)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Button({ assistant.confirmNow(step) }, Modifier.heightIn(min = 48.dp)) {
            Text(if (step.plan is Plan.Message) "Send" else "Call now")
        }
        if (step.plan is Plan.Message) Quiet("Say it again") { assistant.sayAgain(step) }
        Quiet("Cancel", close)
    }
}

/** A thin line that empties as the countdown runs out. */
@Composable
private fun Countdown(left: Int, total: Int) {
    val shown by animateFloatAsState(left.toFloat() / total, tween(1_000, easing = LinearEasing), label = "countdown")
    Box(
        Modifier.fillMaxWidth(0.5f).height(3.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.outlineVariant)
            .semantics { contentDescription = "Sending in $left seconds" },
    ) {
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

/** A small mark that says nothing will really be sent. */
@Composable
private fun TestMark() = Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.End,
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    Text(
        "  TEST",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { contentDescription = "Test mode, nothing is sent" },
    )
}

@Composable
private fun Small(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

@Composable
private fun StartOver(assistant: Assistant) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.Center) {
        Quiet("Speak again") { assistant.listen() }
        Languages(assistant)
    }
}

/** PL · EN, the chosen one lit. */
@Composable
private fun Languages(assistant: Assistant) {
    Row(verticalAlignment = Alignment.CenterVertically) {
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
                    style = MaterialTheme.typography.labelLarge,
                    color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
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
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)

/** Long texts scroll, so that the buttons below always stay on screen. */
@Composable
private fun ColumnScope.Body(text: String, center: Boolean = false) = Text(
    text,
    Modifier.weight(1f, fill = false).heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
    textAlign = if (center) TextAlign.Center else TextAlign.Start,
)

@Composable
private fun Busy(text: String) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Quiet(label: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }
