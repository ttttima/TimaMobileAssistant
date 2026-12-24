package com.tima.mobileassistant

/** Apps Beeper can reach. [ids] are the starts of Beeper's protocol names, checked on the S25. */
enum class Platform(val label: String, val ids: List<String>, val packageName: String?) {
    MESSENGER("Messenger", listOf("facebook", "messenger"), "com.facebook.orca"),
    INSTAGRAM("Instagram", listOf("instagram"), "com.instagram.android"),
    TELEGRAM("Telegram", listOf("telegram"), "org.telegram.messenger"),
    WHATSAPP("WhatsApp", listOf("whatsapp"), "com.whatsapp"),
    SIGNAL("Signal", listOf("signal"), "org.thoughtcrime.securesms");

    fun matches(protocol: String) = ids.any { protocol.startsWith(it, ignoreCase = true) }

    companion object {
        fun of(protocol: String) = entries.find { it.matches(protocol) }
    }
}

data class Chat(
    val roomId: String,
    val title: String,
    val protocol: String,
    val oneToOne: Boolean,
    val lastActivity: Long,
)

/** One row of the phone's contacts. */
data class Phone(val contactName: String, val number: String, val label: String)

data class Person(
    val id: String,
    val nickname: String,
    val aliases: List<String> = emptyList(),
    val platform: Platform? = null,
    val roomId: String? = null,
    val chatTitle: String? = null,
    val number: String? = null,
) {
    val names get() = listOf(nickname) + aliases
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
    /** [draft] is null when the text still has to be translated from English. */
    data class Message(val who: Who, val platform: Platform?, val draft: Draft?) : Command
    /** [app] is set when a Messenger, Instagram or similar call was asked for, which isn't supported. */
    data class Call(val who: Who, val app: Platform?) : Command
    data object Unknown : Command
}

sealed interface ChatMatch {
    data class Found(val chat: Chat) : ChatMatch
    /** Several fit, or only similar names do. Never pick one, ask. May be empty. */
    data class Unsure(val options: List<Chat>) : ChatMatch
}
