package com.tima.mobileassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsTest {
    private fun bar(vararg labels: String) = labels.map { Seen(it, 0.06f) }

    @Test fun `call buttons in both languages`() {
        for (label in listOf(
            "Audio call", "Voice call", "Start an audio call", "Start audio call with Tomek", "Call",
            "Połączenie głosowe", "Rozpocznij połączenie głosowe", "Rozpocznij połączenie audio z Tomek", "Rozmowa głosowa", "Zadzwoń",
        )) assertEquals(label, 0, CallScreen.callButton(bar(label), false))
    }

    @Test fun `other buttons are never the call button`() {
        for (label in listOf(
            "Video call", "Połączenie wideo", "Rozpocznij rozmowę wideo", "Missed audio call", "Nieodebrane połączenie głosowe",
            "Call back", "Zadzwoń ponownie", "Audio call ended", "Voice message", "Calls",
        )) assertNull(label, CallScreen.callButton(bar(label), false))
    }

    @Test fun `only the title bar counts`() {
        val message = listOf(Seen("Zadzwoń", 0.5f), Seen("Tomek", 0.5f))
        assertNull(CallScreen.callButton(message, false))
        assertEquals(0, CallScreen.callButton(message, true))
        assertFalse(CallScreen.shows(listOf("Tomek"), message))
    }

    @Test fun `the right name has to be on top`() {
        assertTrue(CallScreen.shows(listOf("Tomek Żak"), bar("Tomek Zak, Active now")))
        assertTrue(CallScreen.shows(listOf("Inny", "tomek_z"), bar("tomek_z")))
        assertFalse(CallScreen.shows(listOf("Tomek Żak"), bar("Tomek")))
        assertFalse(CallScreen.shows(listOf("Kamil"), bar("Kamila")))
        assertFalse(CallScreen.shows(listOf("", "🙂"), bar("Tomek")))
    }

    @Test fun `links to a chat`() {
        assertEquals(listOf("fb-messenger://user-thread/12345", "https://m.me/12345"), Calls.links(Platform.MESSENGER, "12345", null))
        assertEquals(listOf("https://m.me/tomek.t"), Calls.links(Platform.MESSENGER, "12345", "tomek.t"))
        assertEquals("https://ig.me/m/tomek_t", Calls.links(Platform.INSTAGRAM, "12345", "tomek_t").first())
        assertTrue(Calls.links(Platform.INSTAGRAM, "12345", null).isEmpty())
        assertEquals(listOf("tg://openmessage?user_id=12345"), Calls.links(Platform.TELEGRAM, "12345", null))
        assertTrue(Calls.links(Platform.WHATSAPP, "12345", "x").isEmpty())
    }

    @Test fun `ids from beeper`() {
        assertEquals("123456", Calls.numberIn("@telegram_123456:beeper.local"))
        assertEquals("100012345678901", Calls.numberIn("@messenger_100012345678901:beeper.local"))
        assertNull(Calls.numberIn("@tomek:beeper.com"))
        assertNull(Calls.numberIn("@x_123456:98765.local"))
        assertNull(Calls.numberIn(""))
    }

    @Test fun `usernames in any form`() {
        for (typed in listOf("tomek_t", " @tomek_t ", "https://www.instagram.com/tomek_t/?hl=pl", "m.me/tomek_t")) {
            assertEquals("tomek_t", Calls.cleanHandle(typed))
        }
        assertNull(Calls.cleanHandle(" @ "))
    }

    @Test fun `beeper names for each app`() {
        for (name in listOf("facebook", "facebookgo", "Messenger", "local-facebook", "fb", "meta")) assertEquals(name, Platform.MESSENGER, Platform.of(name))
        for (name in listOf("instagram", "instagramgo", "meta-instagram")) assertEquals(name, Platform.INSTAGRAM, Platform.of(name))
        assertEquals(Platform.TELEGRAM, Platform.of("telegram"))
        assertNull(Platform.of("discord"))
    }
}
