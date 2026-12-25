package com.tima.mobileassistant

/** Apps Beeper can reach. [ids] are parts of Beeper's protocol names. */
enum class Platform(val label: String, val ids: List<String>, val packageName: String?) {
    MESSENGER("Messenger", listOf("facebook", "messenger", "fb", "meta"), "com.facebook.orca"),
    INSTAGRAM("Instagram", listOf("instagram"), "com.instagram.android"),
    TELEGRAM("Telegram", listOf("telegram"), "org.telegram.messenger"),
    WHATSAPP("WhatsApp", listOf("whatsapp"), "com.whatsapp"),
    SIGNAL("Signal", listOf("signal"), "org.thoughtcrime.securesms");

    /** Beeper's names vary ("facebookgo", "local-facebook"), so any part of the name counts. */
    fun matches(protocol: String) = ids.any { protocol.contains(it, ignoreCase = true) }

    companion object {
        /** Messenger's "meta" also turns up in Instagram's names, so every other app wins over it. */
        fun of(protocol: String) = entries.filter { it.matches(protocol) }.minByOrNull { it == MESSENGER }
    }
}

data class Chat(
    val roomId: String,
    val title: String,
    val protocol: String,
    val oneToOne: Boolean,
    val lastActivity: Long,
)

const val BOT = "\uD83E\uDD16"

data class Person(
    val id: String,
    val nickname: String,
    val aliases: List<String> = emptyList(),
    val platform: Platform? = null,
    val roomId: String? = null,
    val chatTitle: String? = null,
    /** Username in the app of [platform], for calls. */
    val handle: String? = null,
    /** Every message to this person ends with 🤖. */
    val bot: Boolean = false,
) {
    val names get() = listOf(nickname) + aliases

    /** [text] as it is sent to this person. */
    fun signed(text: String) = if (bot && text.isNotBlank() && !text.endsWith(BOT)) "$text $BOT" else text
}

sealed interface Who {
    /** The name as spoken, any grammatical case ("Tomkowi"). */
    data class Named(val spoken: String) : Who
    /** "him", "jej": the last person messaged or called. */
    data object Last : Who
}

/** [sure] is false when the text may still be worded wrongly; it is then never sent without a tap. */
data class Draft(val text: String, val sure: Boolean)

sealed interface Command {
    /** A command about one person. [platform] is null when no app was named. */
    sealed interface Contact : Command {
        val who: Who
        val platform: Platform?
    }

    /** [draft] is null when the text still has to be translated from English. */
    data class Message(override val who: Who, override val platform: Platform?, val draft: Draft?) : Contact
    data class Call(override val who: Who, override val platform: Platform?) : Contact
    data object Unknown : Command
}

sealed interface ChatMatch {
    data class Found(val chat: Chat) : ChatMatch
    /** Several fit, or only similar names do. Never pick one, ask. May be empty. */
    data class Unsure(val options: List<Chat>) : ChatMatch
}
