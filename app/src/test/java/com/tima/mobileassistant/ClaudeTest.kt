package com.tima.mobileassistant

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeTest {
    private fun answer(action: String, person: String, platform: String = "none", message: String = "") =
        JSONObject().put("action", action).put("person", person).put("platform", platform).put("message", message).toString()

    private fun response(text: String, stop: String = "end_turn") = JSONObject()
        .put("stop_reason", stop)
        .put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "thinking").put("thinking", "").put("signature", "x"))
                .put(JSONObject().put("type", "text").put("text", text)),
        )
        .toString()

    private fun JSONArray.strings() = (0 until length()).map(::getString)

    private fun failure(json: String): String =
        assertThrows(Exception::class.java) { Claude.parse(json) }.message.orEmpty()

    @Test fun request() {
        val command = "napisz \"hej\" do Basi\nżółw"
        val body = JSONObject(Claude.requestBody(command))
        assertEquals(setOf("model", "max_tokens", "system", "messages", "output_config"), body.keys().asSequence().toSet())
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertEquals(1024, body.getInt("max_tokens"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        assertEquals(command, messages.getJSONObject(0).getString("content"))
        val output = body.getJSONObject("output_config")
        assertEquals("low", output.getString("effort"))
        assertEquals("json_schema", output.getJSONObject("format").getString("type"))
        val schema = output.getJSONObject("format").getJSONObject("schema")
        assertFalse(schema.getBoolean("additionalProperties"))
        assertEquals(schema.getJSONObject("properties").keys().asSequence().toSet(), schema.getJSONArray("required").strings().toSet())
        assertEquals(
            listOf("messenger", "instagram", "telegram", "whatsapp", "signal", "none"),
            schema.getJSONObject("properties").getJSONObject("platform").getJSONArray("enum").strings(),
        )
    }

    @Test fun message() {
        assertEquals(
            Command.Message(Who.Named("Tomek"), null, Draft("spoznie sie", true)),
            Claude.parse(response(answer("message", "Tomek", message = "spoznie sie"))),
        )
        assertEquals(
            Command.Message(Who.Last, Platform.INSTAGRAM, Draft("przyjdziesz?", true)),
            Claude.parse(response(answer("message", "LAST", "instagram", "przyjdziesz?"))),
        )
    }

    @Test fun messageStyleIsEnforced() {
        assertEquals(
            Command.Message(Who.Named("Basia"), null, Draft(MessageStyle.apply("Spóźnię się, sorry."), true)),
            Claude.parse(response(answer("message", "Basia", message = "Spóźnię się, sorry."))),
        )
    }

    @Test fun call() {
        assertEquals(Command.Call(Who.Named("babcia"), null), Claude.parse(response(answer("call", "babcia"))))
        assertEquals(Command.Call(Who.Last, Platform.WHATSAPP), Claude.parse(response(answer("call", "LAST", "whatsapp"))))
    }

    @Test fun unknown() {
        listOf(
            answer("other", "Tomek"),
            answer("message", "", message = "hej"),
            answer("message", "Tomek"),
            answer("message", "Tomek", message = " "),
            answer("call", " "),
        ).forEach { assertEquals(Command.Unknown, Claude.parse(response(it))) }
    }

    @Test fun onlyFinishedAnswersAreUsed() {
        val good = answer("message", "Tomek", message = "hej")
        assertTrue(failure(response(good, "refusal")).contains("won't"))
        assertTrue(failure(response(good, "max_tokens")).contains("cut off"))
        assertTrue(failure(response(good, "something_new")).contains("couldn't be used"))
    }

    @Test fun brokenAnswersDontLeakText() {
        listOf(
            "sekret",
            "{}",
            response("sekret"),
            response("""{"action":"message","person":"sekret"}"""),
            """{"stop_reason":"end_turn","content":[]}""",
            """{"stop_reason":"end_turn","content":["sekret"]}""",
        ).forEach { assertEquals("Claude's answer couldn't be used. Try again", failure(it)) }
    }

    @Test fun badKeyFailsWithoutNetworkOrLeak() {
        listOf("", "sekret\n", "sekret ż").forEach {
            assertEquals(Claude.errorFor(401), Claude.understand(it, "hej").exceptionOrNull()?.message)
        }
        assertEquals(Command.Unknown, Claude.understand("", " ").getOrThrow())
    }

    @Test fun statusMessages() {
        assertTrue(Claude.errorFor(401).contains("key"))
        assertTrue(Claude.errorFor(402).contains("credit"))
        assertEquals(Claude.errorFor(402), Claude.errorFor(400))
        assertTrue(Claude.errorFor(429).contains("limit"))
        assertEquals(Claude.errorFor(500), Claude.errorFor(529))
    }

    @Test fun `cost from token usage`() {
        org.junit.Assert.assertEquals(0.0006, Claude.cost("""{"usage":{"input_tokens":1000,"output_tokens":1000}}"""), 1e-9)
        org.junit.Assert.assertEquals(0.002, Claude.cost("""{"content":[]}"""), 1e-9)
    }
}
