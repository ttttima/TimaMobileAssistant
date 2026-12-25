package com.tima.mobileassistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val peopleFile = AtomicFile(File(context.filesDir, "people.json"))

    var language: String
        get() = store.getString("language", null) ?: "pl-PL"
        set(value) = store.edit { putString("language", value) }

    /** Flattened component name of the chosen speech service, or null for automatic. */
    var speechService: String?
        get() = store.getString("speechService", null)
        set(value) = store.edit { putString("speechService", value) }

    /** Everything works, but no message is sent and no call button is pressed. */
    var testMode: Boolean
        get() = BuildConfig.DEBUG || store.getBoolean("testMode", true)
        set(value) = store.edit { putBoolean("testMode", value) }

    var countdownSeconds: Int
        get() = store.getInt("countdownSeconds", 2)
        set(value) = store.edit { putInt("countdownSeconds", value) }

    /** What the screen shows while it listens. */
    var look: Look
        get() = store.getString("look", null).let { saved -> Look.entries.find { it.name == saved } } ?: Look.STAR
        set(value) = store.edit { putString("look", value.name) }

    /** The person "him" and "her" refer to. */
    var lastPersonId: String?
        get() = store.getString("lastPersonId", null)
        set(value) = store.edit { putString("lastPersonId", value) }

    /** Encrypted at rest. Null when none is saved or it can't be decrypted. Slow, call off the main thread. */
    var apiKey: String?
        get() = store.getString("apiKey", null)?.let { KeyBox.open(it, "apiKey") }
        set(value) {
            val key = value?.trim().orEmpty()
            store.edit { if (key.isEmpty()) remove("apiKey") else putString("apiKey", KeyBox.close(key, "apiKey")) }
        }

    /** Groq key for Whisper speech, encrypted like [apiKey]. Slow, call off the main thread. */
    var groqKey: String?
        get() = store.getString("groqKey", null)?.let { KeyBox.open(it, "groqKey") }
        set(value) {
            val key = value?.trim().orEmpty()
            store.edit { if (key.isEmpty()) remove("groqKey") else putString("groqKey", KeyBox.close(key, "groqKey")) }
        }

    /** What Claude cost this calendar month, in US dollars, counted from each answer. */
    val claudeSpent: Double
        get() = if (store.getString("claudeMonth", null) == thisMonth()) store.getLong("claudeMicros", 0) / 1e6 else 0.0

    fun addClaudeCost(usd: Double) = synchronized(PEOPLE_LOCK) {
        val total = claudeSpent + usd
        store.edit { putString("claudeMonth", thisMonth()).putLong("claudeMicros", (total * 1e6).toLong()) }
    }

    private fun thisMonth() = java.time.YearMonth.now().toString()

    var people: List<Person>
        get() = synchronized(PEOPLE_LOCK) {
            try {
                PeopleJson.decode(peopleFile.readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                emptyList()
            }
        }
        set(value) = synchronized(PEOPLE_LOCK) {
            val out = peopleFile.startWrite()
            try {
                out.write(PeopleJson.encode(value).encodeToByteArray())
                peopleFile.finishWrite(out)
            } catch (e: Exception) {
                peopleFile.failWrite(out)
                throw e
            }
        }

    /** Adds the person, or replaces the one with the same id. */
    fun save(person: Person): Unit = synchronized(PEOPLE_LOCK) {
        val all = people
        people = if (all.any { it.id == person.id }) all.map { if (it.id == person.id) person else it } else all + person
    }

    fun delete(id: String): Unit = synchronized(PEOPLE_LOCK) {
        people = people.filter { it.id != id }
        if (lastPersonId == id) lastPersonId = null
    }

    private companion object {
        val PEOPLE_LOCK = Any()
    }
}

/** Encrypts with a key that never leaves the Android Keystore. */
private object KeyBox {
    private const val STORE = "AndroidKeyStore"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    fun close(text: String, alias: String): String {
        // A new key every time, so a damaged old one can't block saving.
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.encodeToByteArray()), Base64.NO_WRAP)
    }

    fun open(boxed: String, alias: String): String? = try {
        val bytes = Base64.decode(boxed, Base64.NO_WRAP)
        val key = KeyStore.getInstance(STORE).apply { load(null) }.getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    } catch (_: Exception) {
        null
    }
}

object PeopleJson {
    fun encode(people: List<Person>): String = JSONArray(
        people.map {
            JSONObject()
                .put("id", it.id)
                .put("nickname", it.nickname)
                .put("aliases", JSONArray(it.aliases))
                .putOpt("platform", it.platform?.name)
                .putOpt("roomId", it.roomId)
                .putOpt("chatTitle", it.chatTitle)
                .putOpt("handle", it.handle)
                .apply { if (it.bot) put("bot", true) }
        }
    ).toString()

    fun decode(json: String): List<Person> {
        val array = try {
            JSONArray(json)
        } catch (_: JSONException) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val nickname = item.text("nickname") ?: return@mapNotNull null
            val aliases = item.optJSONArray("aliases") ?: JSONArray()
            Person(
                id = item.text("id") ?: nickname,
                nickname = nickname,
                aliases = (0 until aliases.length()).mapNotNull { n ->
                    if (aliases.isNull(n)) null else aliases.optString(n).ifBlank { null }
                },
                platform = Platform.entries.find { it.name == item.text("platform") },
                roomId = item.text("roomId"),
                chatTitle = item.text("chatTitle"),
                handle = item.text("handle"),
                bot = item.optBoolean("bot"),
            )
        }
    }

    // optString alone turns a JSON null into the word "null".
    private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).ifBlank { null }
}

enum class Look { STAR, GLOW }

val LANGUAGES = listOf("pl-PL" to "Polski", "en-US" to "English")
