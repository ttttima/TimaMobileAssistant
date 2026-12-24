package com.tima.mobileassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MessageStyleTest {
    private val table = mapOf(
        "Kupiłem żółty rower." to "kupilem zolty rower",
        "ZAŻÓŁĆ GĘŚLĄ JAŹŃ" to "zazolc gesla jazn",
        "Café, Müller, ß" to "cafe muller ss",
        "no nie wiem..." to "no nie wiem",
        "no… nie wiem…" to "no nie wiem",
        "ok.super,extra" to "ok super extra",
        "hej , co tam ?" to "hej co tam ?",
        "co?! serio!" to "co?! serio!",
        "ok.!" to "ok!",
        "raz\ndwa\r\n\ttrzy\u00a0cztery\u2028pięć" to "raz dwa trzy cztery piec",
        "kocham ❤️ 👨‍👩‍👧 🇵🇱 1️⃣" to "kocham ❤️ 👨‍👩‍👧 🇵🇱 1️⃣",
        "o 12.30" to "o 12:30",
        "o 12.30." to "o 12:30",
        "o 12.30 złapię cię" to "o 12:30 zlapie cie",
        "od 9.15-10.45" to "od 9:15-10:45",
        "o 12:30, potem 7:05" to "o 12:30 potem 7:05",
        "3,5" to "3 przecinek 5",
        "1.500 zł" to "1500 zl",
        "mam 3.45 średnią" to "mam 3 przecinek 45 srednia",
        "średnia 4.50" to "srednia 4 przecinek 50",
        "na wersji 1.20" to "na wersji 1 przecinek 20",
        "3.5 km" to "3 przecinek 5 km",
        "3.50 zł" to "3 przecinek 50 zl",
        "3,50zł" to "3 przecinek 50zl",
        "1.250,50 zł" to "1250 przecinek 50 zl",
        "1,2,3" to "1 2 3",
        "3, 5" to "3 5",
        "24.12.2026" to "24 12 2026",
        "24.12" to "24 12",
        "99.99" to "99 przecinek 99",
        "5…6" to "5 6",
        "0,5 l" to "0 przecinek 5 l",
        ".,…" to "",
        "" to "",
        "  a   b  " to "a b",
    )

    @Test fun followsTheRule() = table.forEach { (from, to) -> assertEquals(to, MessageStyle.apply(from)) }

    @Test fun secondTimeChangesNothing() = table.keys.forEach {
        val once = MessageStyle.apply(it)
        assertEquals(once, MessageStyle.apply(once))
    }

    @Test fun neverLeavesForbiddenCharacters() {
        val alphabet = "aĄżŁÉ 1257.,…:?\n🙂"
        val random = java.util.Random(1)
        repeat(20_000) {
            val text = List(random.nextInt(12)) { alphabet[random.nextInt(alphabet.length - 2)] }.joinToString("")
            val result = MessageStyle.apply(text)
            assertFalse(result, Regex("""[.,…\n]|  |[^\x00-\x7f]|[A-Z]|^ | $""").containsMatchIn(result))
            assertEquals(result, MessageStyle.apply(result))
            // Every number is still there, none merged with its neighbour.
            if (!thousands.containsMatchIn(text)) assertEquals(numbers(text), numbers(result))
        }
    }

    private fun numbers(text: String) = Regex("""\d+""").findAll(text).map { it.value }.toList()
    private val thousands = Regex("""\d\.\d{3}""")
}
