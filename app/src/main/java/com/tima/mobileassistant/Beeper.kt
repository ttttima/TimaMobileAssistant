package com.tima.mobileassistant

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri

/** Client for https://developers.beeper.com/android/content-providers */
object Beeper {
    const val PACKAGE = "com.beeper.android"
    const val READ = "com.beeper.android.permission.READ_PERMISSION"
    const val SEND = "com.beeper.android.permission.SEND_PERMISSION"
    private val CHATS: Uri = Uri.parse("content://com.beeper.api/chats")
    private val CONTACTS: Uri = Uri.parse("content://com.beeper.api/contacts")
    private val MESSAGES: Uri = Uri.parse("content://com.beeper.api/messages")

    fun isInstalled(context: Context) = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun canRead(context: Context) =
        context.checkSelfPermission(READ) == PackageManager.PERMISSION_GRANTED

    /** Blocking, call off the main thread. Fails with a readable reason instead of an empty list. */
    fun chats(context: Context, limit: Int): Result<List<Chat>> = runCatching {
        check(isInstalled(context)) { "Beeper isn't installed" }
        check(canRead(context)) { "Beeper read permission is missing" }
        val uri = CHATS.buildUpon().appendQueryParameter("limit", limit.toString()).build()
        val cursor = checkNotNull(context.contentResolver.query(uri, null, null, null, null)) {
            "Beeper returned nothing. Open Beeper once and try again"
        }
        cursor.use {
            val room = it.getColumnIndexOrThrow("roomId")
            val title = it.getColumnIndexOrThrow("title")
            val protocol = it.getColumnIndexOrThrow("protocol")
            val oneToOne = it.getColumnIndexOrThrow("oneToOne")
            val timestamp = it.getColumnIndexOrThrow("timestamp")
            buildList {
                while (it.moveToNext()) {
                    add(
                        Chat(
                            roomId = it.getString(room) ?: continue,
                            title = it.getString(title).orEmpty(),
                            protocol = it.getString(protocol).orEmpty(),
                            // The docs don't say how the provider encodes booleans.
                            oneToOne = it.getString(oneToOne).orEmpty().lowercase() in setOf("1", "true"),
                            lastActivity = it.getLong(timestamp),
                        )
                    )
                }
            }
        }
    }

    /** Blocking, call off the main thread. The other person's id in their own app, or null when Beeper doesn't tell. */
    fun networkId(context: Context, roomId: String): String? = runCatching {
        val uri = CONTACTS.buildUpon().appendQueryParameter("roomIds", roomId).build()
        context.contentResolver.query(uri, null, null, null, null)?.use {
            val id = it.getColumnIndexOrThrow("id")
            val me = it.getColumnIndexOrThrow("itsMe")
            buildSet {
                while (it.moveToNext()) if (it.getString(me).orEmpty().lowercase() !in setOf("1", "true")) add(it.getString(id).orEmpty())
            }
        }?.singleOrNull()?.let(Calls::numberIn)
    }.getOrNull()

    /** Blocking, call off the main thread. Tries once: a repeat could send the message twice. */
    fun send(context: Context, roomId: String, text: String, test: Boolean): Result<Unit> = runCatching {
        check(isInstalled(context)) { "Beeper isn't installed" }
        check(context.checkSelfPermission(SEND) == PackageManager.PERMISSION_GRANTED) {
            "Beeper send permission is missing. Allow it in the app"
        }
        val message = MessageStyle.apply(text)
        check(message.isNotBlank()) { "The message is empty" }
        if (test || BuildConfig.DEBUG) return@runCatching

        val uri = MESSAGES.buildUpon()
            .appendQueryParameter("roomId", roomId)
            .appendQueryParameter("text", message)
            .build()
        val sent = try {
            // Beeper's docs pass null here, but Android crashes on null values between two apps.
            context.contentResolver.insert(uri, ContentValues())
        } catch (_: Exception) {
            // Android puts the whole Uri, message included, in some of these exceptions.
            null
        }
        checkNotNull(sent) { "Beeper didn't confirm the message. Check the chat in Beeper before trying again" }
    }
}
