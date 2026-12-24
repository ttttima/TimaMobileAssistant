package com.tima.mobileassistant

import com.tima.mobileassistant.Platform.INSTAGRAM
import com.tima.mobileassistant.Platform.MESSENGER
import org.junit.Assert.assertEquals
import org.junit.Test

class MatchingTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 2_000 * day
    private fun chat(title: String, days: Int, protocol: String = "facebookgo", direct: Boolean = true) =
        Chat("$title/$protocol/$days", title, protocol, direct, now - days * day)

    private fun match(spoken: String, vararg chats: Chat, person: Person? = null, platform: Platform? = null) =
        Matching.chat(spoken, person, platform, chats.toList(), now)
    private fun found(chat: Chat) = ChatMatch.Found(chat)
    private fun unsure(vararg chats: Chat) = ChatMatch.Unsure(chats.toList())

    @Test fun peopleByNicknameOrAlias() {
        val tomek = Person("1", "tomek", listOf("klement"))
        val basia = Person("2", "basia")
        val other = Person("3", "Tomek")
        val all = listOf(tomek, basia, other)
        assertEquals(listOf(tomek, other), Matching.people("Tomkowi", all))
        assertEquals(listOf(tomek), Matching.people("klementa", all))
        assertEquals(emptyList<Person>(), Matching.people("tomasza", all))
    }

    @Test fun onlyDirectChatsOnTheRightPlatform() {
        val group = chat("Tomek i reszta", 0, direct = false)
        val messenger = chat("Tomek", 5)
        val insta = chat("Tomek", 5, "instagramgo")
        assertEquals(found(messenger), match("tomkowi", group, messenger))
        assertEquals(unsure(), match("tomek", group))
        assertEquals(found(insta), match("tomek", messenger, insta, platform = INSTAGRAM))
        val person = Person("1", "tomek", platform = MESSENGER)
        assertEquals(found(messenger), match("tomek", messenger, insta, person = person))
        assertEquals(found(insta), match("tomek", messenger, insta, person = person, platform = INSTAGRAM))
        assertEquals(unsure(messenger, insta), match("tomek", messenger, insta))
    }

    @Test fun personsNamesReplaceTheSpokenOne() {
        val handle = chat("mr_lumii", 1)
        val person = Person("1", "klement", listOf("mr lumii"))
        assertEquals(found(handle), match("klementowi", handle, person = person))
        assertEquals(unsure(), match("klementowi", handle))
    }

    @Test fun newestWinsOnlyWhenClearlyNewer() {
        for ((newest, second, clear) in listOf(
            Triple(7, 365, true), Triple(0, 14, true), Triple(0, 13, false), Triple(7, 21, true),
            Triple(7, 20, false), Triple(100, 200, false), Triple(100, 300, true), Triple(3, 3, false),
            Triple(-1, 14, true),
        )) {
            val a = chat("Tomek Kowalski", newest)
            val b = chat("Tomek Nowak", second)
            assertEquals("$newest/$second", if (clear) found(a) else unsure(a, b), match("tomka", a, b))
        }
        val a = chat("Tomek Kowalski", 7)
        val b = chat("Tomek Nowak", 9)
        val c = chat("Tomek", 365)
        assertEquals(unsure(a, b, c), match("tomka", c, b, a))
    }

    @Test fun beingNewerNeverDecidesBetweenDifferentNames() {
        for ((spoken, newest, second) in listOf(
            Triple("Kamila", "Kamila Nowak", "Kamil Kowalski"), Triple("Kamila", "Kamil Kowalski", "Kamila Nowak"),
            Triple("oli", "Oli", "Ola"), Triple("mamy", "Mama Tomka", "Mama"), Triple("tomka", "Mama Tomka", "Tomek"),
            Triple("basi", "Tomek Basi", "Basia"),
        )) {
            val a = chat(newest, 0)
            val b = chat(second, 90)
            assertEquals("$spoken: $newest/$second", unsure(a, b), match(spoken, a, b))
        }
        val kamil = chat("Kamil", 90)
        assertEquals(found(kamil), match("kamilowi", kamil, chat("Kamila", 0)))
    }

    @Test fun someoneElsesMotherIsOnlyOffered() {
        val mother = chat("Mama Tomka", 1)
        assertEquals(unsure(mother), match("tomka", mother))
        assertEquals(unsure(mother), match("mamy", mother))
        assertEquals(found(mother), match("mamy tomka", mother))
        val own = chat("Mama \uD83D\uDE42", 1)
        assertEquals(found(own), match("mamie", own))
        val phone = Phone("Mama Tomka", "500 600 700", "mobile")
        assertEquals(emptyList<Phone>(), Matching.phones(listOf("tomka"), listOf(phone)))
        assertEquals(emptyList<Phone>(), Matching.phones(listOf("mamy"), listOf(phone)))
        assertEquals(listOf(phone), Matching.phones(listOf("mamy tomka"), listOf(phone)))
    }

    @Test fun similarNamesAreOnlyOffered() {
        val old = chat("Tomasz Kowalski", 300)
        val new = chat("Tomasz Nowak", 1)
        val barbara = chat("Barbara", 1)
        assertEquals(unsure(old), match("tomkowi", old, barbara))
        assertEquals(unsure(new, old), match("tomek", old, new, barbara))
        assertEquals(unsure(barbara), match("basi", old, barbara))
        assertEquals(unsure(old), match("tomka kowalskiego", old, new))
        assertEquals(unsure(), match("jacek", old, barbara))
        val exact = chat("Tomek", 300)
        assertEquals(found(exact), match("tomek", exact, new))
    }

    @Test fun phonesWithoutDuplicates() {
        val first = Phone("Babcia", "+48 500 600 700", "mobile")
        val same = Phone("Babcia", "500-600-700", "home")
        val zeros = Phone("Babcia", "0048500600700", "home")
        val work = Phone("babcia praca", "500 600 701", "work")
        val dziadek = Phone("Dziadek", "500 600 702", "mobile")
        val all = listOf(first, same, zeros, work, dziadek)
        assertEquals(listOf(first, work), Matching.phones(listOf("babci"), all))
        assertEquals(listOf(first, work, dziadek), Matching.phones(listOf("babcia", "dziadek"), all))
        assertEquals(emptyList<Phone>(), Matching.phones(listOf("basia"), all))
        assertEquals(emptyList<Phone>(), Matching.phones(emptyList(), all))
    }
}
