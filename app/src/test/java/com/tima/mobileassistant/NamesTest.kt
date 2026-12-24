package com.tima.mobileassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    private val cases = mapOf(
        "basia" to "basia basi basie basią basię basiu",
        "tomek" to "tomek tomka tomkowi tomkiem tomku",
        "jacek" to "jacek jacka jackowi jackiem jacku",
        "maciek" to "maciek maćka maćkowi maćkiem maćku",
        "klement" to "klement klementa klementowi klementem klemencie",
        "tata" to "tata taty tacie tatę tatą tato",
        "mama" to "mama mamy mamie mamę mamą mamo",
        "szymon" to "szymon szymona szymonowi szymonem szymonie",
        "konrad" to "konrad konrada konradowi konradem konradzie",
        "kaja" to "kaja kai kaję kają kaju kajo",
        "wiktor" to "wiktor wiktora wiktorowi wiktorem wiktorze",
        "paweł" to "paweł pawła pawłowi pawłem pawle",
        "kacper" to "kacper kacpra kacprowi kacprem kacprze",
        "krzyś" to "krzyś krzysia krzysiowi krzysiem krzysiu",
        "ola" to "ola oli olę olą olu",
        "olek" to "olek olka olkowi olkiem olku",
        "kasia" to "kasia kasi kasię kasią kasiu",
        "antoni" to "antoni antoniego antoniemu antonim",
        "jerzy" to "jerzy jerzego jerzemu jerzym",
        "bruno" to "bruno brunona brunonowi brunonem brunonie bruna brunowi brunem",
        "roman" to "roman romana romanowi romanem romanie",
        "michał" to "michał michała michałowi michałem michale",
        "daniel" to "daniel daniela danielowi danielem danielu",
        "tomasz" to "tomasz tomasza tomaszowi tomaszem tomaszu",
        "kuba" to "kuba kuby kubie kubę kubą kubo",
        "monika" to "monika moniki monice monikę moniką moniko",
        "julia" to "julia julii julię julią julio",
        "kinga" to "kinga kingi kindze kingę kingą kingo",
        "wojciech" to "wojciech wojciecha wojciechowi wojciechem wojciechu",
        "piotr" to "piotr piotra piotrowi piotrem piotrze",
        "nowa" to "nowa nowej nową",
    )

    @Test fun normalizes() {
        val table = mapOf(
            "Łukasz  ŻÓŁĆ" to "lukasz zolc", "mr_lumii" to "mr lumii", " Basia 🌸 " to "basia",
            "Müller, José" to "muller jose", "ąćęłńóśźż" to "acelnoszz", "a.b-c" to "a b c", "🙂" to "", "nr 5" to "nr 5",
        )
        table.forEach { (from, to) -> assertEquals(to, Names.normalize(from)) }
    }

    @Test fun matchesEveryCaseWithAndWithoutPolishLetters() {
        for ((name, forms) in cases) for (form in forms.split(" ")) {
            assertTrue("$form / $name", Names.matches(form, name))
            assertTrue("$form / $name", Names.matches(form.uppercase(), Names.normalize(name)))
            assertTrue("$form / $name", Names.matches(Names.normalize(form), name))
        }
    }

    @Test fun differentNamesNeverMatch() {
        for ((name, _) in cases) for ((other, forms) in cases) {
            if (name == other) continue
            for (form in forms.split(" ")) assertFalse("$form / $name", Names.matches(form, name))
        }
    }

    @Test fun ordinaryWordsAndNearMissesDoNotMatch() {
        val words = ("ze czy do na siema co tam jest ma moze bedzie mam mami tak nie dom domu that the to me i on my " +
            "late text call tomasik tomato kajak maya tatar olga marek barek wiktoria bas tome tomk szyna konkret")
            .split(" ")
        val names = "basia tomek jacek klement tata mama szymon konrad kaja wiktor roman ola".split(" ")
        for (word in words) for (name in names) assertFalse("$word / $name", Names.matches(word, name))
        assertFalse(Names.matches("iwona", "iwo"))
        assertFalse(Names.matches("lea", "leo"))
    }

    @Test fun matchesWordByWord() {
        assertTrue(Names.matches("Tomka Kowalskiego", "Tomek Kowalski"))
        assertTrue(Names.matches("Basi Kowalskiej", "Basia Kowalska"))
        assertFalse(Names.matches("Tomka", "Tomek Kowalski"))
        assertFalse(Names.matches("Tomka Kowalskiego", "Tomek"))
        assertFalse(Names.matches("Tomka Nowaka", "Tomek Kowalski"))
        assertFalse(Names.matches("", "Tomek"))
        assertFalse(Names.matches("", ""))
        assertFalse(Names.matches("🙂", "🌸"))
    }

    @Test fun matchesTitles() {
        listOf(
            "tomkowi" to "Tomek Kowalski", "kowalskiego tomka" to "Tomek Kowalski", "lumii" to "mr_lumii",
            "mr lumii" to "mr_lumii", "MR_LUMII" to "mr_lumii", "basią" to "🌸 Basia 🌸", "tomek" to "tomek.nowak",
        ).forEach { (said, title) -> assertTrue("$said / $title", Names.matchesTitle(said, title)) }
        listOf(
            "tomek" to "Tomasz Kowalski", "tomek tomek" to "Tomek Kowalski", "tomek nowak" to "Tomek Kowalski",
            "" to "Tomek", "tomek" to "", "lum" to "mr_lumii",
        ).forEach { (said, title) -> assertFalse("$said / $title", Names.matchesTitle(said, title)) }
    }
}
