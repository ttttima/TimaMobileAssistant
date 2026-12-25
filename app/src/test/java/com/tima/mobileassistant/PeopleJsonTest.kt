package com.tima.mobileassistant

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleJsonTest {
    private val full = Person(
        id = "1", nickname = "tomek", aliases = listOf("tomasz", "tomcio"), platform = Platform.MESSENGER,
        roomId = "!room:example", chatTitle = "Tomek \"T\"", handle = "tomek.t",
    )

    @Test fun roundTrip() {
        val people = listOf(full, Person("2", "basia"))
        assertEquals(people, PeopleJson.decode(PeopleJson.encode(people)))
        assertEquals(emptyList<Person>(), PeopleJson.decode(PeopleJson.encode(emptyList())))
    }

    @Test fun format() {
        val array = JSONArray(PeopleJson.encode(listOf(full, Person("2", "basia"))))
        assertEquals("MESSENGER", array.getJSONObject(0).getString("platform"))
        assertEquals(setOf("id", "nickname", "aliases"), array.getJSONObject(1).keys().asSequence().toSet())
    }

    @Test fun missingAndNullFields() {
        val json = """[{"nickname":"kaja"},{"id":"3","nickname":"wiktor","aliases":["w",null],"platform":"FAX","roomId":null,"extra":1}]"""
        assertEquals(
            listOf(Person("kaja", "kaja"), Person("3", "wiktor", listOf("w"))),
            PeopleJson.decode(json),
        )
    }

    @Test fun unusableEntriesAreSkipped() {
        assertEquals(listOf(Person("1", "dziadek")), PeopleJson.decode("""[1,null,{"id":"9"},{"id":"1","nickname":"dziadek"}]"""))
        listOf("", "{}", "[{", "null").forEach { assertEquals(emptyList<Person>(), PeopleJson.decode(it)) }
    }

    @Test fun `bot sign`() {
        val bot = Person("9", "zosia", bot = true)
        assertEquals(bot, PeopleJson.decode(PeopleJson.encode(listOf(bot))).single())
        assertEquals("siema \uD83E\uDD16", bot.signed("siema"))
        assertEquals("siema \uD83E\uDD16", bot.signed(bot.signed("siema")))
        assertEquals("siema", Person("1", "tomek").signed("siema"))
        assertEquals("ok \uD83E\uDD16", MessageStyle.apply(bot.signed("ok")))
    }
}
