package com.tima.mobileassistant

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Links that open someone's chat, where [CallService] then presses the call button. Later links are for when the first doesn't work. */
data class CallRoute(val links: List<Intent>)

object Calls {
    val PLATFORMS = listOf(Platform.MESSENGER, Platform.INSTAGRAM, Platform.TELEGRAM)

    fun isInstalled(context: Context, platform: Platform) =
        platform.packageName?.let { context.packageManager.getLaunchIntentForPackage(it) } != null

    /** Blocking, call off the main thread. Null when there is no way to find the person's chat in the app. */
    fun route(context: Context, plan: Plan.Call): CallRoute? {
        val id = Beeper.networkId(context, plan.roomId)
        val handle = plan.person.handle?.takeIf { plan.person.platform == plan.platform }
        return links(plan.platform, id, handle).ifEmpty { null }?.let { links ->
            CallRoute(links.map { Intent(Intent.ACTION_VIEW, Uri.parse(it)).setPackage(plan.platform.packageName).newTask() })
        }
    }

    internal fun links(platform: Platform, id: String?, handle: String?): List<String> = when (platform) {
        Platform.MESSENGER -> (handle ?: id)?.let { who ->
            listOfNotNull("fb-messenger://user-thread/$who".takeIf { who.all(Char::isDigit) }, "https://m.me/$who")
        }
        // Instagram's links only take the username, which Beeper doesn't tell.
        Platform.INSTAGRAM -> handle?.let { listOf("https://ig.me/m/$it", "instagram://user?username=$it") }
        Platform.TELEGRAM -> id?.let { listOf("tg://openmessage?user_id=$it") }
        else -> null
    }.orEmpty()

    /** "@telegram_123456:beeper.local" is user 123456. The docs don't describe these ids, so anything else is null. */
    internal fun numberIn(contactId: String): String? =
        Regex("""(?:^|[_@:.])(\d{5,20})(?=$|[:@.])""").findAll(contactId).map { it.groupValues[1] }.distinct().singleOrNull()

    /** "@name", "m.me/name" and "https://instagram.com/name?x=1" all mean "name". */
    fun cleanHandle(typed: String): String? =
        typed.trim().substringBefore('?').trimEnd('/').substringAfterLast('/').removePrefix("@")
            .filter { it.isLetterOrDigit() || it in "._-" }.ifEmpty { null }

    private fun Intent.newTask() = addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Something on the screen of a chat app. [top] is its middle, from 0 at the top of the screen to 1. */
internal data class Seen(val label: String, val top: Float)

/** Finds the way to a voice call on the screen of a chat app, in Polish and English. */
internal object CallScreen {
    private val CALL = Regex(
        "((start|make|begin) )?((a|an) )?(audio|voice) call( (with|to) .*)?( button)?|call|" +
            "((rozpocznij|zacznij|nawiaz|wykonaj) )?(polaczenie|rozmowe|rozmowa) (audio|glosow[eay])( (z|do) .*)?|zadzwon"
    )
    private val ON_THE_WAY = mapOf(
        Platform.TELEGRAM to Regex("more options|wiecej opcji"),
        Platform.INSTAGRAM to Regex("message|wiadomosc|wyslij wiadomosc"),
    )

    /** Only the title bar counts: names and "call back" buttons also appear between the messages. */
    private const val TITLE_BAR = 0.2f

    /** Pressing call is only safe while the bar on top shows one of [names]. */
    fun shows(names: List<String>, screen: List<Seen>): Boolean {
        val wanted = names.map(Names::normalize).filter { it.isNotEmpty() }
        return screen.any { seen -> seen.top < TITLE_BAR && " ${Names.normalize(seen.label)} ".let { bar -> wanted.any { " $it " in bar } } }
    }

    fun callButton(screen: List<Seen>, menuOpen: Boolean): Int? =
        screen.indexOfFirst { (menuOpen || it.top < TITLE_BAR) && CALL.matches(Names.normalize(it.label)) }.takeIf { it >= 0 }

    /** A menu or a profile page that hides the call button. */
    fun detour(platform: Platform, screen: List<Seen>): Int? {
        val way = ON_THE_WAY[platform] ?: return null
        return screen.indexOfFirst { way.matches(Names.normalize(it.label)) }.takeIf { it >= 0 }
    }
}

/**
 * Messenger, Instagram and Telegram don't let other apps start a call, so this presses their call button.
 * It only looks at the screen during the few seconds after the user asked for a call.
 */
class CallService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var note: View? = null

    override fun onServiceConnected() { running = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (running === this) running = null
        scope.cancel()
        removeNote()
        super.onDestroy()
    }

    /** The first link is already open. With [test] the button is found but not pressed. */
    private fun press(plan: Plan.Call, links: List<Intent>, test: Boolean) {
        job?.cancel()
        job = scope.launch {
            val name = plan.person.nickname
            val names = listOfNotNull(plan.chatTitle, plan.person.handle?.takeIf { plan.person.platform == plan.platform })
            var rightChat = false
            var detourTaken = false
            var seenBefore = false
            for (link in links.indices) {
                if (link > 0) try {
                    startActivity(links[link])
                } catch (_: ActivityNotFoundException) {
                    continue
                }
                repeat(SECONDS_PER_LINK * 1_000 / LOOK_EVERY) {
                    delay(LOOK_EVERY.toLong())
                    val nodes = screenOf(plan.platform)
                    val screen = nodes.map { it.first }
                    // An open menu can cover the name, which was checked just before it was opened.
                    val menuOpen = detourTaken && plan.platform == Platform.TELEGRAM
                    if (!menuOpen && !CallScreen.shows(names, screen)) {
                        seenBefore = false
                        return@repeat
                    }
                    rightChat = true
                    val button = CallScreen.callButton(screen, menuOpen)
                    if (button == null) {
                        val detour = CallScreen.detour(plan.platform, screen)
                        if (!detourTaken && detour != null && seenBefore) {
                            detourTaken = click(nodes[detour].second)
                            // A menu that is still opening ignores clicks.
                            seenBefore = false
                        } else {
                            seenBefore = true
                        }
                        return@repeat
                    }
                    // Twice in a row, so that a screen that is still changing is never pressed.
                    if (!seenBefore) {
                        seenBefore = true
                        return@repeat
                    }
                    if (test) return@launch say("Test: ready to call $name, the button wasn't pressed")
                    if (click(nodes[button].second)) return@launch
                }
                if (rightChat) break
            }
            val app = plan.platform.label
            say(if (rightChat) "No call button found in $app. Nobody was called" else "Couldn't open the chat with $name in $app. Nobody was called")
        }
    }

    /** A toast from an app that isn't in front needs the notification permission. This doesn't. */
    private fun say(text: String) {
        removeNote()
        val density = resources.displayMetrics.density
        val side = (20 * density).toInt()
        val view = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(Palette.WhiteSmoke.toArgb())
            setPadding(side, side * 3 / 4, side, side * 3 / 4)
            background = GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(Palette.ShadowGrey2.toArgb())
                setStroke(density.toInt(), Palette.Gunmetal.toArgb())
            }
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val place = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = side * 5
            windowAnimations = android.R.style.Animation_Toast
        }
        getSystemService(WindowManager::class.java).addView(view, place)
        note = view
        view.postDelayed({ if (note === view) removeNote() }, 4_000)
    }

    private fun removeNote() {
        note?.let { getSystemService(WindowManager::class.java).removeView(it) }
        note = null
    }

    private fun screenOf(platform: Platform): List<Pair<Seen, AccessibilityNodeInfo>> {
        val height = resources.displayMetrics.heightPixels.toFloat()
        val place = Rect()
        val found = mutableListOf<Pair<Seen, AccessibilityNodeInfo>>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            val label = node.contentDescription?.ifBlank { null } ?: node.text
            if (!label.isNullOrBlank()) {
                node.getBoundsInScreen(place)
                found += Seen(label.toString(), place.exactCenterY() / height) to node
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        windows.mapNotNull { it.root }.filter { it.packageName == platform.packageName }.forEach(::visit)
        return found
    }

    private fun click(node: AccessibilityNodeInfo): Boolean =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    companion object {
        private const val LOOK_EVERY = 250
        private const val SECONDS_PER_LINK = 7
        private var running: CallService? = null

        fun isOn(context: Context): Boolean {
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return on.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(context, CallService::class.java) }
        }

        /** False when Android hasn't started the service. */
        fun press(plan: Plan.Call, links: List<Intent>, test: Boolean): Boolean {
            (running ?: return false).press(plan, links, test)
            return true
        }

        val ready get() = running != null

        /** Shows a result after the assistant has closed. */
        fun say(context: Context, text: String) {
            running?.say(text) ?: Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }

        /** A new command replaces a call that is still being set up. */
        fun cancel() { running?.job?.cancel() }
    }
}
