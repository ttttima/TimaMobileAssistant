package com.tima.mobileassistant

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Records until you stop talking, then has Whisper on Groq's free tier write it down.
 * One recording at a time. Events arrive on the main thread.
 */
class GroqSpeech(private val events: Speech.Events) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var run = 0

    /** [language] is like "pl-PL". [names] help Whisper spell people's names. Microphone permission must be granted. */
    @SuppressLint("MissingPermission")
    fun start(key: String, language: String, names: List<String>) {
        val mine = ++run
        fun post(block: () -> Unit) = main.post { if (run == mine) block() }
        thread(name = "groq") {
            val audio = try {
                record(mine) { level -> post { if (level < 0) events.onListening() else events.onLevel(level) } }
            } catch (_: Exception) {
                null
            }
            if (run != mine) return@thread
            when {
                audio == null -> post { events.onSpeechError("The microphone couldn't be opened. Try again") }
                audio.isEmpty() -> post { events.onSpeechError("Didn't hear anything") }
                else -> {
                    post { events.onLevel(0f) }
                    val result = transcribe(key, wav(audio), language.substringBefore('-'), names)
                    post {
                        result.fold(
                            { text -> if (text.isBlank()) events.onSpeechError("Couldn't make out any words") else events.onFinal(listOf(text)) },
                            { events.onSpeechError(it.message ?: "Groq didn't answer. Try again") },
                        )
                    }
                }
            }
        }
    }

    fun stop() { run++ }

    /** Raw 16-bit samples, or empty when nobody spoke. [level] gets -1 once the microphone is on, then 0..1. */
    @SuppressLint("MissingPermission")
    private fun record(mine: Int, level: (Float) -> Unit): ByteArray {
        val chunk = RATE / 10
        val size = max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk * 4)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        check(mic.state == AudioRecord.STATE_INITIALIZED)
        val out = ByteArrayOutputStream()
        val samples = ShortArray(chunk)
        try {
            mic.startRecording()
            level(-1f)
            var floor = Float.MAX_VALUE
            var spoke = false
            var quiet = 0
            var chunks = 0
            while (run == mine) {
                val read = mic.read(samples, 0, chunk)
                if (read <= 0) continue
                chunks++
                var sum = 0.0
                for (i in 0 until read) sum += samples[i] * samples[i].toDouble()
                val db = 20 * log10(sqrt(sum / read).coerceAtLeast(1.0) / 32768).toFloat()
                // The quietest moment so far is the room's own noise.
                floor = minOf(floor, db)
                level(((db - floor) / 30).coerceIn(0f, 1f))
                val bytes = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until read) bytes.putShort(samples[i])
                out.write(bytes.array())
                val loud = db > floor + 12 && chunks > 3
                if (loud) { spoke = true; quiet = 0 } else quiet++
                when {
                    spoke && quiet >= END_SILENCE -> break
                    !spoke && chunks >= GIVE_UP -> return ByteArray(0)
                    chunks >= LONGEST -> break
                }
            }
            return if (spoke) out.toByteArray() else ByteArray(0)
        } finally {
            mic.release()
        }
    }

    private fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(pcm.size); put(pcm)
    }.array()

    private class Failure(message: String) : Exception(message)

    /** Blocking. Its error messages are always one of the fixed texts below, safe to show. */
    private fun transcribe(key: String, wav: ByteArray, language: String, names: List<String>): Result<String> = try {
        if (key.isEmpty() || key.any { it !in '!'..'~' }) throw Failure(WRONG_KEY)
        val boundary = UUID.randomUUID().toString()
        val body = ByteArrayOutputStream().apply {
            fun field(name: String, value: String) =
                write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
            field("model", "whisper-large-v3-turbo")
            field("language", language)
            field("response_format", "json")
            field("temperature", "0")
            if (names.isNotEmpty()) field("prompt", names.distinct().take(40).joinToString(", "))
            write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
            write(wav)
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()
        val connection = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 15_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.outputStream.use { it.write(body) }
            when (val status = connection.responseCode) {
                200 -> Result.success(JSONObject(connection.inputStream.use { it.readBytes().decodeToString() }).optString("text").trim())
                401, 403 -> throw Failure(WRONG_KEY)
                429 -> throw Failure("Groq's free limit is used up for now. Try again in a while")
                else -> throw Failure(if (status >= 500) "Groq isn't working right now. Try again in a minute" else "Groq couldn't write that down (code $status)")
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Failure) {
        Result.failure(e)
    } catch (_: SocketTimeoutException) {
        Result.failure(Failure("Groq took too long. Try again"))
    } catch (_: IOException) {
        Result.failure(Failure("Can't reach Groq. Check your internet connection"))
    } catch (_: Exception) {
        // Others could quote the key, so they are never passed on.
        Result.failure(Failure("Something went wrong with Groq. Try again"))
    }

    private companion object {
        const val RATE = 16_000
        /** In tenths of a second. */
        const val END_SILENCE = 12
        const val GIVE_UP = 60
        const val LONGEST = 200
        const val WRONG_KEY = "The Groq key isn't right. Check it in settings"
    }
}
