package com.tima.mobileassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantFlowTest {
    private val tomek = Person("1", "tomek")
    private val chat = Chat("room1", "Tomek", "telegram", true, 0)

    private fun message(name: String, draft: Draft?) = Command.Message(Who.Named(name), null, draft)
    private val sure = message("tomek", Draft("hej", sure = true))
    private val unsure = message("tomek", Draft("hej", sure = false))
    private val untranslated = message("tomek", null)

    private fun best(vararg texts: String) = bestReading(texts.toList(), { it == "tomek" }) {
        if (it == "noise") Command.Unknown else if (it == "him") Command.Call(Who.Last, null) else Command.Call(Who.Named(it), null)
    }.first

    @Test fun `first reading with a known person wins`() {
        assertEquals("tomek", best("noise", "domek", "tomek"))
        assertEquals("him", best("domek", "him", "tomek"))
    }

    @Test fun `without a known person the first reading stays`() = assertEquals("noise", best("noise", "domek"))

    @Test fun `ai is asked only when the rules are not enough`() {
        assertFalse(needsAi(sure))
        assertFalse(needsAi(Command.Call(Who.Last, null)))
        assertTrue(needsAi(unsure))
        assertTrue(needsAi(untranslated))
        assertTrue(needsAi(Command.Unknown))
    }

    @Test fun `a usable ai answer replaces the rules`() {
        assertEquals(Outcome.Run(sure), settle(Command.Unknown, Result.success(sure)))
        assertEquals(Outcome.Run(sure), settle(unsure, Result.success(sure)))
    }

    @Test fun `an unsure draft stays unsure without the ai`() {
        for (answer in listOf(null, Result.failure(Exception("offline")), Result.success(Command.Unknown), Result.success(untranslated))) {
            assertEquals(Outcome.Run(unsure), settle(unsure, answer))
        }
    }

    @Test fun `an untranslated message is never run`() {
        val noKey = settle(untranslated, null) as Outcome.Explain
        assertTrue(noKey.offerSettings)
        assertEquals(Outcome.Explain("offline"), settle(untranslated, Result.failure(Exception("offline"))))
        assertTrue(settle(untranslated, Result.success(Command.Unknown)) is Outcome.Explain)
    }

    @Test fun `an unknown command is explained`() {
        assertTrue(settle(Command.Unknown, null) is Outcome.Explain)
        assertTrue(settle(Command.Unknown, Result.success(Command.Unknown)) is Outcome.Explain)
    }

    @Test fun `a chat is remembered for a known person`() {
        val linked = linked(tomek, "Tomkowi", chat, listOf(tomek))
        assertEquals(tomek.copy(roomId = "room1", chatTitle = "Tomek", platform = Platform.TELEGRAM), linked)
    }

    @Test fun `an existing link is not replaced`() {
        val old = tomek.copy(roomId = "room0", chatTitle = "T", platform = Platform.SIGNAL)
        assertEquals(old, linked(old, "tomek", chat, listOf(old)))
    }

    @Test fun `an unknown name becomes a person or another name of one`() {
        val new = linked(null, "tomcio", chat, emptyList())
        assertEquals(listOf("Tomek", "tomcio"), new.names)
        assertEquals("room1", new.roomId)
        val old = tomek.copy(roomId = "room1")
        assertEquals(old.copy(aliases = listOf("tomcio")), linked(null, "tomcio", chat, listOf(old)))
    }

    @Test fun `an unknown name is remembered in its basic form`() {
        val new = linked(null, "Tomkowi", chat.copy(title = "Tomek Nowak"), emptyList())
        assertEquals(listOf("Tomek Nowak", "Tomek"), new.names)
    }

    @Test fun `a number is remembered and the chat link kept`() {
        val old = tomek.copy(roomId = "room1")
        assertEquals(old.copy(number = "1"), numbered(old, "tomek", Phone("Tomek", "1", ""), listOf(old)))
        assertNull(numbered(null, "kaja", Phone("Kaja", "2", ""), listOf(old)).roomId)
    }

    @Test fun `a name is not added twice`() = assertEquals(tomek, tomek.withAlias("Tomek"))
}
