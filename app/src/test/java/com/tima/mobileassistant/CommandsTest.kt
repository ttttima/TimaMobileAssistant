package com.tima.mobileassistant

import com.tima.mobileassistant.Platform.INSTAGRAM
import com.tima.mobileassistant.Platform.MESSENGER
import com.tima.mobileassistant.Platform.SIGNAL
import com.tima.mobileassistant.Platform.TELEGRAM
import com.tima.mobileassistant.Platform.WHATSAPP
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandsTest {
    private val people = "basia tomek jacek klement dziadek babcia mama szymon konrad kaja wiktor".split(" ")
    private fun parse(text: String, names: List<String> = people) =
        Commands.parse(text) { spoken -> names.any { Names.matches(spoken, it) } }

    private fun sure(text: String) = Draft(text, true)
    private fun unsure(text: String) = Draft(text, false)
    private fun to(name: String, draft: Draft?, app: Platform? = null) = Command.Message(Who.Named(name), app, draft)
    private fun last(draft: Draft?, app: Platform? = null) = Command.Message(Who.Last, app, draft)
    private fun call(name: String, app: Platform? = null) = Command.Call(Who.Named(name), app)
    private fun check(vararg table: Pair<String, Command>) =
        table.forEach { (text, command) -> assertEquals(text, command, parse(text)) }

    @Test fun namesInEveryPosition() = check(
        "napisz do Tomka że się spóźnię" to to("Tomka", sure("spoznie sie")),
        "napisz do tomka ze sie spoznie" to to("tomka", sure("spoznie sie")),
        "Napisz do Tomka, że się spóźnię." to to("Tomka", sure("spoznie sie")),
        "napisz babci że będę za 5 minut" to to("babci", sure("bede za 5 minut")),
        "powiedz Tomkowi że nie przyjdę" to to("Tomkowi", sure("nie przyjde")),
        "daj znać Basi że już jadę" to to("Basi", sure("juz jade")),
        "daj Basi znać że już jadę" to to("Basi", sure("juz jade")),
        "przekaż dziadkowi że zapomniałem kluczy" to to("dziadkowi", sure("zapomnialem kluczy")),
        "wyślij wiadomość do Jacka że czekam" to to("Jacka", sure("czekam")),
        "wyślij Jackowi wiadomość że czekam" to to("Jackowi", sure("czekam")),
        "hej, proszę napisz do Wiktora siema" to to("Wiktora", sure("siema")),
        "napisz do Konrada: siema co tam" to to("Konrada", sure("siema co tam")),
        "napisz do Kai" to to("Kai", unsure("")),
        "napisz do Pawła Kowalskiego że czekam" to to("Pawła Kowalskiego", sure("czekam")),
        "napisz do pawla ze czekam" to to("pawla", sure("czekam")),
        "napisz do Tomka Kowalskiego że czekam" to to("Tomka Kowalskiego", sure("czekam")),
        "napisz do Tomka Siema co tam" to to("Tomka", sure("siema co tam")),
    )

    @Test fun longestKnownNameWins() {
        val names = listOf("tomek", "tomek kowalski", "siostra tomka")
        assertEquals(to("tomka kowalskiego", sure("siema")), parse("napisz do tomka kowalskiego siema", names))
        assertEquals(to("siostry tomka", sure("siema")), parse("napisz do siostry tomka siema", names))
        assertEquals(to("tomka", sure("siema")), parse("napisz do tomka siema", names))
    }

    @Test fun pronounsMeanTheLastPerson() = check(
        "napisz do niego siema" to last(sure("siema")),
        "napisz jej że czekam" to last(sure("czekam")),
        "odpisz mu że nie mogę" to last(sure("nie moge")),
        "spytaj ją czy przyjdzie" to last(sure("przyjdziesz?")),
        "zadzwoń do niej" to Command.Call(Who.Last, null),
        "połącz mnie z nim" to Command.Call(Who.Last, null),
        "text her that I'm late" to last(null),
        "call him" to Command.Call(Who.Last, null),
        "napisz do jej mamy że czekam" to Command.Unknown,
        "powiedz jej mamie że czekam" to Command.Unknown,
        "tell her mom I'm late" to Command.Unknown,
        "call her brother" to Command.Unknown,
    )

    @Test fun platforms() = check(
        "napisz na messengerze do Tomka siema" to to("Tomka", sure("siema"), MESSENGER),
        "napisz do Tomka na insta że czekam" to to("Tomka", sure("czekam"), INSTAGRAM),
        "napisz do Tomka na Instagramie siema" to to("Tomka", sure("siema"), INSTAGRAM),
        "napisz przez telegram do Tomka siema" to to("Tomka", sure("siema"), TELEGRAM),
        "napisz do niego na whatsappie siema" to last(sure("siema"), WHATSAPP),
        "napisz do Tomka na signalu siema" to to("Tomka", sure("siema"), SIGNAL),
        "text Tomek on instagram that I'm late" to to("Tomek", null, INSTAGRAM),
        "text Tomek via telegram hello" to to("Tomek", null, TELEGRAM),
        "send a message on instagram to Tomek saying hi" to to("Tomek", null, INSTAGRAM),
        "napisz do Tomka na razie" to to("Tomka", sure("na razie")),
        "napisz do Tomka siema na messengerze" to to("Tomka", unsure("siema na messengerze")),
        "zadzwoń na messengerze do Tomka" to call("Tomka", MESSENGER),
        "zadzwoń do Tomka na messengerze" to call("Tomka", MESSENGER),
        "call Tomek on instagram" to call("Tomek", INSTAGRAM),
    )

    @Test fun calls() = check(
        "zadzwoń do Tomka" to call("Tomka"),
        "zadzwoń do Tomka." to call("Tomka"),
        "proszę zadzwoń do Tomka teraz proszę" to call("Tomka"),
        "przedzwoń do babci" to call("babci"),
        "połącz mnie z Basią" to call("Basią"),
        "zadzwoń do Pawła Kowalskiego" to call("Pawła Kowalskiego"),
        "zadzwoń do Tomka Kowalskiego" to call("Tomka Kowalskiego"),
        "call Tomek" to call("Tomek"),
        "can you call Tomek please" to call("Tomek"),
        "phone babcia" to call("babcia"),
        "ring Jacek right now" to call("Jacek"),
        "zadzwoń do Tomka jutro" to Command.Unknown,
        "zadzwoń do Tomka za 5 minut" to Command.Unknown,
        "zadzwoń do Tomka i Basi" to Command.Unknown,
        "zadzwoń" to Command.Unknown,
        "zadzwoń po taksówkę" to Command.Unknown,
        "call me a taxi" to Command.Unknown,
        "call my brother" to Command.Unknown,
    )

    @Test fun englishIsLeftToTranslate() = check(
        "text Tomek that I'll be late" to to("Tomek", null),
        "text tomek i will be late" to to("tomek", null),
        "message Tomek hello" to to("Tomek", null),
        "tell Basia to come" to to("Basia", null),
        "ask Basia if she is coming" to to("Basia", null),
        "write to Tomek hello" to to("Tomek", null),
        "send a message to Tomek that I'm late" to to("Tomek", null),
        "send Tomek a message that I'm late" to to("Tomek", null),
        "text Tomek" to to("Tomek", unsure("")),
        "text Tomek Kowalski that I'm late" to to("Tomek Kowalski", null),
        "text Tomek Kowalski hello" to Command.Unknown,
        "text Tomek and Basia hello" to Command.Unknown,
        "send Tomek the photo" to Command.Unknown,
        "tell me a joke" to Command.Unknown,
        "write a poem" to Command.Unknown,
        "write code" to Command.Unknown,
    )

    @Test fun everythingElseIsUnknown() = check(
        "" to Command.Unknown, "   " to Command.Unknown, "..." to Command.Unknown, "🙂" to Command.Unknown,
        "napisz" to Command.Unknown, "napisz do" to Command.Unknown,
        "napisz że się spóźnię do Tomka" to Command.Unknown,
        "napisz ze sie spoznie do tomka" to Command.Unknown,
        "napisz siema do tomka" to Command.Unknown,
        "napisz Siema do Tomka" to Command.Unknown,
        "napisz do Tomka i Basi siema" to Command.Unknown,
        "napisz do wszystkich siema" to Command.Unknown,
        "jaka jest pogoda" to Command.Unknown,
        "Tomek" to Command.Unknown,
        "daj Tomkowi książkę" to Command.Unknown,
    )

    private fun statement(body: String) = (parse("napisz do Tomka $body") as Command.Message).draft

    @Test fun firstPersonStatementsAreSure() = mapOf(
        "ze nie moge" to "nie moge",
        "że cię kocham" to "kocham cie",
        "że się nie spóźnię" to "nie spoznie sie",
        "że się trochę spóźnię" to "troche sie spoznie",
        "że ci oddam 20 zł" to "oddam ci 20 zl",
        "że napiszę jutro" to "napisze jutro",
        "że chcę spać" to "chce spac",
        "że zrobię to jutro" to "zrobie to jutro",
        "ze zrobie to jutro" to "zrobie to jutro",
        "ze zapomnialem ksiazki" to "zapomnialem ksiazki",
        "że byłam w szkole" to "bylam w szkole",
        "że chciałbym pogadać" to "chcialbym pogadac",
        "że będę o 12.30" to "bede o 12:30",
        "że jestem w domu i czekam" to "jestem w domu i czekam",
        "że ja nie idę" to "ja nie ide",
        "że jestem u Basi" to "jestem u basi",
    ).forEach { (body, text) -> assertEquals(body, sure(text), statement(body)) }

    @Test fun doubtfulStatementsNeedATap() = mapOf(
        "ze napisze jutro" to "napisze jutro",
        "ze chce spac" to "chce spac",
        "ze zrobi to jutro" to "zrobi to jutro",
        "że mu oddam" to "mu oddam",
        "że go kocham" to "go kocham",
        "że mam jej książkę" to "mam jej ksiazke",
        "że ma przyjść" to "ma przyjsc",
        "że jest głupi" to "jest glupi",
        "że powinien przyjść" to "powinien przyjsc",
        "że zapomniał książkę" to "zapomnial ksiazke",
        "że przyjdę jak skończy" to "przyjde jak skonczy",
        "że jak skończy to zadzwonię" to "jak skonczy to zadzwonie",
        "że czekam aż wróci" to "czekam az wroci",
        "że obiad gotowy" to "obiad gotowy",
        "że lubię Tomka" to "lubie tomka",
        "ze ja kocham" to "ja kocham",
        "że ją kocham" to "ja kocham",
        "że się w domu uczę" to "sie w domu ucze",
        "żeby przyszedł" to "zeby przyszedl",
        "ze" to "",
        "o imprezie" to "o imprezie",
        "życzenia" to "zyczenia",
        "kowalskiego ze czekam" to "kowalskiego ze czekam",
        "kiedy przyjdzie" to "kiedy przyjdzie",
    ).forEach { (body, text) -> assertEquals(body, unsure(text), statement(body)) }

    @Test fun verbatim() {
        mapOf(
            "siema co tam" to "siema co tam", "co robisz?" to "co robisz?", "o której będziesz" to "o ktorej bedziesz",
            "wszystkiego najlepszego! 🎂" to "wszystkiego najlepszego! 🎂",
        ).forEach { (body, text) -> assertEquals(body, sure(text), statement(body)) }
        check(
            "powiedz Tomkowi gdzie jestem" to to("Tomkowi", unsure("gdzie jestem")),
            "powiedz Tomkowi czy przyjdzie" to to("Tomkowi", unsure("przyjdziesz?")),
        )
    }

    private fun question(body: String) = (parse("zapytaj Tomka $body") as Command.Message).draft

    @Test fun questionsAreTurnedToTheRecipient() = mapOf(
        "czy przyjdzie" to "przyjdziesz?", "czy przyjedzie jutro" to "przyjedziesz jutro?", "czy idzie" to "idziesz?",
        "czy jedzie do Basi" to "jedziesz do basi?", "czy ma czas" to "masz czas?", "czy może" to "mozesz?",
        "czy może przyjść" to "mozesz przyjsc?", "czy będzie o 17" to "bedziesz o 17?", "czy chce iść" to "chcesz isc?",
        "czy chce się spotkać" to "chcesz sie spotkac?", "czy wie" to "wiesz?", "co robi" to "co robisz?",
        "czy jest w domu" to "jestes w domu?", "o której wróci" to "o ktorej wrocisz?", "czy zdąży" to "zdazysz?",
        "kiedy zadzwoni" to "kiedy zadzwonisz?", "czy gra dzisiaj" to "grasz dzisiaj?", "czy śpi" to "spisz?",
        "czy nie śpi" to "nie spisz?",
        "czy już jest" to "juz jestes?", "czy jutro przyjdzie?" to "jutro przyjdziesz?", "gdzie jest" to "gdzie jestes?",
        "jak wróci" to "jak wrocisz?", "ile ma" to "ile masz?", "kiedy przyjdzie." to "kiedy przyjdziesz?",
        "czy będzie w tym tygodniu" to "bedziesz w tym tygodniu?",
    ).forEach { (body, text) -> assertEquals(body, sure(text), question(body)) }

    @Test fun doubtfulQuestionsNeedATap() = mapOf(
        "czy Basia przyjdzie" to "basia przyjdzie?", "czy przyjdzie Basia" to "przyjdzie basia?",
        "czy będzie obiad" to "bedzie obiad?", "co jest" to "co jest?", "jak idzie" to "jak idzie?",
        "kiedy jest sprawdzian" to "kiedy jest sprawdzian?", "czy nie ma" to "nie ma?", "czy może być" to "moze byc?",
        "czy chcę iść" to "chce isc?", "czy idzie z nim" to "idzie z nim?", "czy lubi psy" to "lubi psy?",
        "o pracę domową" to "o prace domowa", "czy" to "", "co tam" to "co tam?",
        "czy jest na to czas" to "jest na to czas?", "czy może przyjdzie" to "moze przyjdzie?",
    ).forEach { (body, text) -> assertEquals(body, unsure(text), question(body)) }

    @Test fun askingVariants() = check(
        "spytaj się Tomka czy przyjdzie" to to("Tomka", sure("przyjdziesz?")),
        "zapytaj się babci kiedy wróci" to to("babci", sure("kiedy wrocisz?")),
        "napisz do Tomka czy przyjdzie" to to("Tomka", sure("przyjdziesz?")),
        "spytaj Tomka" to to("Tomka", unsure("")),
    )

    // --- found by trying to make it send something wrong ---

    private fun needsTap(vararg texts: String) = texts.forEach {
        assertEquals(it, false, ((parse(it) as? Command.Message)?.draft ?: unsure("")).sure)
    }

    @Test fun secondCommandsAndRecipientsAreNotSent() = needsTap(
        "Napisz do Basi, Tomka i Jacka siema", "napisz do basi tomka siema", "napisz do niego albo do niej siema",
        "napisz do basi siema a do tomka czesc", "napisz do Basi cześć i do Tomka też",
        "napisz do basi siema i napisz do tomka czesc", "napisz do tomka ze czekam napisz do basi siema",
        "napisz do Konrada, nie, do Wiktora siema", "napisz do tomka siema to znaczy do basi",
        "napisz do basi siema albo nie", "napisz do tomka że czekam anuluj", "napisz do tomka siema wyslij",
    )

    @Test fun instructionsAreNotSent() = needsTap(
        "napisz do tomka jutro siema", "napisz do tomka za 5 minut siema", "napisz do tomka 3 razy siema",
        "napisz do tomka jak bede w domu", "napisz do tomka teraz", "napisz do tomka po angielsku kocham cie",
        "napisz do tomka jakas mila wiadomosc", "napisz do tomka krotkie zyczenia", "napisz do tomka niech przyjdzie",
        "napisz do tomka siema kropka co tam znak zapytania", "wyslij basi 20 zl", "wyslij basi moje zdjecie",
        "przekaz basi pozdrowienia", "napisz do basi na discordzie siema", "napisz do tomka że czekam na insta",
        "zapytaj tomka czy przyjdzie na messengerze", "napisz do tomka wejdz na example.com",
    )

    @Test fun halfAName() = needsTap(
        "napisz do tomka nowaka siema", "napisz do tomka z klasy siema", "napisz do tomka z klasy czekam na ciebie",
        "napisz do cioci kasi siema", "napisz do mr lumii siema", "napisz do drugiego tomka siema",
    )

    @Test fun wordsAboutTheRecipient() = needsTap(
        "napisz do basi co lubi", "napisz do basi gdzie mieszka", "napisz do basi dlaczego nie odpisuje",
        "napisz do basi hej co robi", "napisz do basi co u niej", "napisz do basi idzie jutro do szkoly?",
        "zapytaj Basię czy był w szkole", "zapytaj Tomka czy była w szkole", "zapytaj basie czy moze jutro padac",
        "zapytaj Basię czy jest w porządku", "napisz do tomka ze kupi 100 gram sera",
    )

    @Test fun capitalsAfterANameStartTheMessage() = check(
        "Napisz do Kasi Cześć co tam" to to("Kasi", sure("czesc co tam")),
        "Napisz do Kasi Tak, będę." to to("Kasi", sure("tak bede")),
        "Napisz do Basi Jutro nie idę" to to("Basi", sure("jutro nie ide")),
        "Powiedz Basi Dobranoc." to to("Basi", sure("dobranoc")),
        "napisz do Kasi Nowak siema" to to("Kasi Nowak", unsure("siema")),
        "zadzwoń do Basi Teraz" to call("Basi"),
    )

    @Test fun someoneElseThanTheLastPerson() = listOf(
        "napisz jego szefowi siema", "powiedz jego nauczycielowi czesc", "napisz jej kuzynowi siema",
        "powiedz jej przyjaciolce ze czekam", "napisz im ze czekam", "napisz do nich siema",
    ).forEach { assertEquals(it, Command.Unknown, parse(it)) }

    @Test fun simpleCommandsStaySure() = check(
        "napisz jej mam problem" to last(sure("mam problem")),
        "Napisz do Basi: \"Cześć, co tam?\"" to to("Basi", sure("czesc co tam?")),
        "napisz do tomka,siema" to to("tomka", sure("siema")),
        "Napisz do Basi wiadomość: siema" to to("Basi", sure("siema")),
        "Napisz do Basi na fejsie siema" to to("Basi", sure("siema"), MESSENGER),
        "napisz do tomka ide spac dobranoc" to to("tomka", sure("ide spac dobranoc")),
        "napisz do tomka dzieki za zyczenia" to to("tomka", sure("dzieki za zyczenia")),
        "napisz do tomka mam pytanie" to to("tomka", sure("mam pytanie")),
        "napisz do tomka gdzie mam przyjsc" to to("tomka", sure("gdzie mam przyjsc")),
        "napisz do tomka zadzwon do mnie" to to("tomka", sure("zadzwon do mnie")),
        "Napisz do dziadka, że kończę o 15." to to("dziadka", sure("koncze o 15")),
        "napisz do tomka ze musimy pogadac" to to("tomka", sure("musimy pogadac")),
        "odpisz tomkowi ze tak" to to("tomkowi", sure("tak")),
    )
}
