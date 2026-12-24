package com.tima.mobileassistant

import java.text.Normalizer
import java.util.Locale

private val SPACES = Regex("""[\s\p{Z}]+""")
private val SPECIAL_LETTERS = mapOf(
    'ł' to "l", 'ø' to "o", 'đ' to "d", 'ð' to "d", 'ħ' to "h", 'ı' to "i",
    'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'þ' to "th",
)

private fun lowercasePlain(text: String) = buildString {
    text.lowercase(Locale.ROOT).forEach { append(SPECIAL_LETTERS[it] ?: it) }
}

object Names {
    private val MARKS = Regex("""\p{M}+""")

    fun normalize(text: String): String =
        Normalizer.normalize(lowercasePlain(text), Normalizer.Form.NFKD)
            .replace(MARKS, "")
            .map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("")
            .replace(SPACES, " ")
            .trim()

    fun matches(spoken: String, name: String): Boolean {
        val said = words(spoken)
        val known = words(name)
        return said.isNotEmpty() && said.size == known.size &&
            said.indices.all { said[it] in forms(known[it]) }
    }

    fun matchesTitle(spoken: String, title: String): Boolean {
        val said = words(spoken)
        val titleForms = words(title).map(::forms)
        fun fits(index: Int, used: Set<Int>): Boolean = index == said.size ||
            titleForms.indices.any { it !in used && said[index] in titleForms[it] && fits(index + 1, used + it) }
        return said.isNotEmpty() && fits(0, emptySet())
    }

    /** The words of a title that were meant: "kamila" is Kamila in one title and Kamil in another. */
    fun meantWords(spoken: String, title: String): Set<String> {
        val said = words(spoken)
        return words(title).filter { word -> forms(word).any { it in said } }.toSet()
    }

    private fun words(text: String) = normalize(text).split(" ").filter { it.isNotEmpty() }

    /** Every case form of a nominative, all without Polish letters. */
    private fun forms(name: String): Set<String> {
        if (name.length < 3 || name.last() !in 'a'..'z') return setOf(name)
        val stem = name.dropLast(1)
        return setOf(name) + when {
            name.endsWith("a") -> formsOfA(stem)
            name.endsWith("ie") -> setOf(name + "go", name + "mu", name + "m")
            name.endsWith("i") -> setOf(name + "ego", name + "emu", name + "m")
            name.endsWith("y") -> setOf(stem + "ego", stem + "emu", stem + "ym")
            name.endsWith("o") -> formsOfO(stem)
            name.last() in "eu" -> emptySet()
            else -> masculine(name)
        }
    }

    private fun formsOfA(stem: String): Set<String> {
        val endings = setOf(stem + "e", stem + "o")
        return endings + when (stem.last()) {
            'i' -> setOf(stem, stem + "i", stem + "u")
            'j' -> setOf(stem + "i", stem + "u") + if (stem.dropLast(1).last() in "aeiouy") setOf(stem.dropLast(1) + "i") else emptySet()
            'l' -> setOf(stem + "i", stem + "y", stem + "u")
            'k' -> setOf(stem + "i", stem.dropLast(1) + "ce", stem + "iej")
            'g' -> setOf(stem + "i", stem.dropLast(1) + "dze")
            else -> setOf(stem + "y", locative(stem), stem + "ej")
        }
    }

    private fun formsOfO(stem: String): Set<String> = when {
        // "Lea" and "Iwona" are other people's names.
        stem.endsWith("e") -> setOf(stem + "owi", stem + "em")
        stem.endsWith("i") -> setOf(stem + "a", stem + "owi", stem + "em", stem + "u")
        stem.endsWith("n") || stem.endsWith("g") || stem.endsWith("tt") -> masculine(stem) + masculine(stem + "on")
        else -> masculine(stem)
    }

    private fun masculine(name: String): Set<String> = when {
        name.endsWith("ek") || name.endsWith("ec") ->
            withEndings(name.dropLast(2).removeSuffix("i") + name.last())
        name.endsWith("wel") -> withEndings(name.dropLast(2) + "l")
        name.endsWith("per") || name.endsWith("der") -> withEndings(name) + withEndings(name.dropLast(2) + "r")
        // Without Polish letters Krzyś and Denis end the same.
        name.endsWith("s") -> withEndings(name) + listOf("ia", "iowi", "iem", "iu").map { name + it }
        else -> withEndings(name)
    }

    private fun withEndings(stem: String) =
        setOf(stem + "a", stem + "owi", stem + (if (stem.last() in "kg") "iem" else "em"), locative(stem))

    private fun locative(stem: String) = when {
        Regex("(sz|cz|rz|dz|c|j|k|g|h|el|ol)$").containsMatchIn(stem) -> stem + "u"
        stem.endsWith("l") -> stem + "e"
        stem.endsWith("t") -> stem.dropLast(1) + "cie"
        stem.endsWith("d") -> stem + "zie"
        stem.endsWith("r") -> stem + "ze"
        else -> stem + "ie"
    }
}

/** How every sent message has to look: no capitals, commas, full stops or accented letters. */
object MessageStyle {
    // Not \p{M}: that would also take the variation selectors out of emoji.
    private val ACCENTS = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val THOUSANDS = Regex("""(?<![\d.,])\d{1,3}(?:\.\d{3})+(?=,\d+(?![\d.,]*\d))|(?<![\d.,])[1-9]\d{0,2}\.\d{3}(?!\d|[.,]\d)""")
    private val NUMBER = Regex("""\d+(?:[.,]\d+)+""")
    private val TIME = Regex("""([01]?\d|2[0-3])\.([0-5]\d)""")
    private val DATE = Regex("""(2[4-9]|3[01])\.(0[1-9]|1[0-2])""")
    private val UNIT = Regex("""^\s*([$€£%°]|(zl|zlot\w*|pln|eur|euro|usd|gbp|kg|km|cm|mm|m|gb|mb|proc\w*|litr\w*|metr\w*|stopn\w*|punkt\w*|pkt|sredni\w*)\b)""")
    private val NOT_TIME_BEFORE = Regex("""\b(wersj|sredni|ocen|kurs)\w*\s+$""")
    private val STOPS_INSIDE = Regex("""[.,…。，．、]+(?=[^\s!?)\]"'])""")
    private val STOPS = Regex("""[.,…。，．、]+""")

    fun apply(text: String): String {
        val plain = Normalizer.normalize(
            Normalizer.normalize(lowercasePlain(text), Normalizer.Form.NFD).replace(ACCENTS, ""),
            Normalizer.Form.NFC,
        ).replace(THOUSANDS) { it.value.replace(".", "") }
        return plain
            .replace(NUMBER) { number(it.value, plain.substring(0, it.range.first), plain.substring(it.range.last + 1)) }
            .replace(STOPS_INSIDE, " ")
            .replace(STOPS, "")
            .replace(SPACES, " ")
            .trim()
    }

    private fun number(value: String, before: String, after: String): String {
        val parts = value.split('.', ',')
        return when {
            parts.size > 2 -> parts.joinToString(" ")
            UNIT.containsMatchIn(after) || NOT_TIME_BEFORE.containsMatchIn(before) -> parts.joinToString(" przecinek ")
            TIME.matches(value) -> value.replace('.', ':')
            DATE.matches(value) -> parts.joinToString(" ")
            else -> parts.joinToString(" przecinek ")
        }
    }
}

object Commands {
    private val GLUED = Regex("""(?<=\p{L})[,;:](?=\p{L})""")

    fun parse(text: String, isKnownName: (String) -> Boolean): Command {
        val words = text.replace(GLUED) { "${it.value} " }.split(SPACES).filter { it.isNotEmpty() }.map(::Word)
        return CommandParser(words, isKnownName).parse() ?: Command.Unknown
    }
}

private fun setOfWords(words: String) = words.trim().split(SPACES).toSet()

private class Word(val raw: String) {
    val norm = Names.normalize(raw)
    val clean = raw.trim { !it.isLetterOrDigit() }
    val endsPart = raw.last() in ",.:;!?…"
    val onlyPunctuation = raw.all { it in ",.:;-–—\"" }
    val capitalised = clean.length > 1 && clean[0].isUpperCase() && clean.drop(1).none { it.isUpperCase() }
}

private enum class Verb { WRITE, SAY, ASK, CALL }

private val START_FILLERS = setOfWords(
    "hej ej prosze czy mozesz moglbys moglabys no dobra dobrze ok okej wez sluchaj " +
        "hey please can could would you just",
)
private val END_FILLERS = setOfWords("prosze teraz szybko natychmiast please now right back dzieki thanks")
private val PRONOUNS = setOfWords("jego niego go mu jemu niemu nim jej niej nia ja him her them")
private val FAMILY = Regex("(mam|mat|tat|ojc|brat|brac|siostr|kole|babc|dziad|dziew|chlop|mom|mum|mother|dad|father|bro|sis|friend|boyf|girlf|parent|" +
    "cioc|ciot|wuj|kuzyn|zon|maz|mez|syn|cork|szef|nauczyc|trener|sasiad|narzecz|przyjac|" +
    "boss|husb|wife|teach|cous|uncl|aunt|son|daught|coach|neighb|office).*")
private val CONJUNCTIONS = setOfWords("ze iz czy zeby aby zebym zebys that if whether to saying")
private val QUESTION_WORDS = setOfWords("kiedy gdzie co jak ile")
private val NOT_NAMES = CONJUNCTIONS + QUESTION_WORDS + setOfWords(
    "bo o na w we z do przez i a ten ta mi mnie nam sobie sie nie po za moj moja mojego mojej mojemu moim " +
        "swoj swoja swojego swojej swojemu im ich nich nimi siebie of sms smsa esemesa mail maila email notatke post tweet wszystkim wszystkich wszystkimi kogos komus " +
        "the an my me us i you it our your his their everyone everybody someone back on via about",
)
private val PLATFORM_WORDS = mapOf(
    Platform.MESSENGER to setOfWords("messenger messengerze messengera messengerem mesendzer mesendzerze messanger messangerze facebook facebooku fejs fejsie fb"),
    Platform.INSTAGRAM to setOfWords("insta instagram instagramie instagrama instagramem instagramu ig"),
    Platform.TELEGRAM to setOfWords("telegram telegramie telegrama telegramem telegramu"),
    Platform.WHATSAPP to setOfWords("whatsapp whatsappie whatsappa whatsappem whatsapie whatsapa whatsap"),
    Platform.SIGNAL to setOfWords("signal signalu signala signalem signale"),
)

private class CommandParser(private val words: List<Word>, private val isKnownName: (String) -> Boolean) {
    private var at = 0
    private var english = false
    private var platform: Platform? = null
    private var nameUnclear = false
    private var asksToSend = false

    private fun norm(index: Int = at) = words.getOrNull(index)?.norm
    private fun take(vararg options: String): Boolean = (norm() in options).also { if (it) at++ }

    fun parse(): Command? {
        while (norm() in START_FILLERS) at++
        val spokenVerb = norm() ?: return null
        val verb = when (spokenVerb) {
            "napisz", "odpisz", "wyslij" -> Verb.WRITE
            "powiedz", "przekaz", "daj" -> Verb.SAY
            "spytaj", "zapytaj" -> Verb.ASK
            "zadzwon", "przedzwon", "polacz" -> Verb.CALL
            "text", "message", "tell", "ask", "write", "send" -> Verb.WRITE.also { english = true }
            "call", "phone", "ring" -> Verb.CALL.also { english = true }
            else -> return null
        }
        at++
        if (verb == Verb.ASK) take("sie")
        if (spokenVerb == "polacz") take("mnie")
        val saidZnac = spokenVerb == "daj" && take("znac")
        take("prosze", "please")
        val saidObject = verb == Verb.WRITE && takeObject(spokenVerb)
        takePlatform()
        val preposition = when {
            spokenVerb == "polacz" -> take("z", "ze").also { if (!it) return null }
            english -> take("to")
            else -> take("do")
        }
        val needsProof = !preposition && (!english || spokenVerb == "write")
        val who = takeWho(preposition, needsProof, verb) ?: return null
        if (!preposition && norm() == "do") return null
        if (spokenVerb == "daj" && !saidZnac && !take("znac")) return null
        if (!words[at - 1].endsPart) takePlatform()

        if (verb == Verb.CALL) {
            while (norm() in END_FILLERS || words.getOrNull(at)?.onlyPunctuation == true) at++
            return if (at == words.size) Command.Call(who, platform) else null
        }
        while (words.getOrNull(at)?.onlyPunctuation == true) at++
        // More than one recipient, or a second command.
        if (norm() == "and" || !english && norm() in setOf("i", "oraz", "albo", "lub")) return null
        if (english && nameUnclear) return null
        if (spokenVerb == "send" && !saidObject && !takeObject(spokenVerb)) return null
        if (verb == Verb.WRITE && !english && norm() == "wiadomosc" &&
            (at + 1 == words.size || words[at].endsPart || norm(at + 1) in CONJUNCTIONS || norm(at + 1) in GREETINGS)
        ) at++ else if (spokenVerb == "wyslij" && !saidObject) asksToSend = true

        val body = words.drop(at)
        val draft = when {
            body.isEmpty() -> Draft("", false)
            english -> null
            else -> DraftWriter(body, who, isKnownName, asksToSend).write(verb).let { if (nameUnclear) it.copy(sure = false) else it }
        }
        return Command.Message(who, platform, draft)
    }

    private fun takeObject(verb: String): Boolean = when (verb) {
        "send" -> {
            val start = at
            take("a")
            take("message").also { if (!it) at = start }
        }
        "napisz", "wyslij" -> take("wiadomosc")
        else -> false
    }

    private fun platformAt(index: Int): Platform? {
        if (norm(index) !in setOf("na", "przez", "on", "via")) return null
        return PLATFORM_WORDS.entries.find { norm(index + 1) in it.value }?.key
    }

    private fun takePlatform() {
        if (platform != null) return
        platform = platformAt(at)?.also { at += 2 }
    }

    private fun phrase(count: Int) = words.subList(at, at + count).joinToString(" ") { it.clean }

    private fun endsName(index: Int) =
        index >= words.size || norm(index) in CONJUNCTIONS || platformAt(index) != null

    private fun takeWho(preposition: Boolean, needsProof: Boolean, verb: Verb): Who? {
        val first = words.getOrNull(at) ?: return null
        if (first.norm in PRONOUNS) {
            if (first.norm in setOf("jej", "jego", "her") && isPossessive(preposition)) return null
            at++
            return Who.Last
        }
        if (first.norm.isEmpty() || first.norm in NOT_NAMES) return null

        fun fits(count: Int) = at + count <= words.size &&
            (1 until count).all { !words[at + it - 1].endsPart && !endsName(at + it) && words[at + it].norm.isNotEmpty() }

        val known = (3 downTo 1).firstOrNull { fits(it) && isKnownName(phrase(it)) }
        val surname = fits(2) && words[at + 1].capitalised && words[at + 1].norm !in NOT_SURNAMES
        val count = when {
            known == 1 && surname -> (if (words[at + 1].endsPart || endsName(at + 2)) 2 else 1).also { nameUnclear = !endsName(at + 2) }
            known != null -> known
            needsProof && !provesName(first, verb) -> return null
            surname && (!english || endsName(at + 2)) -> 2.also { nameUnclear = !endsName(at + 2) }
            else -> 1
        }
        val name = phrase(count)
        at += count
        return Who.Named(name)
    }

    /** "her mom", "do jej mamy": someone else than the last person. */
    private fun isPossessive(preposition: Boolean): Boolean {
        if (preposition && !english) return true
        val next = words.getOrNull(at + 1) ?: return false
        // "Him" is "mu", so "napisz jego szefowi" can only be about his boss.
        if (words[at].norm == "jego" && next.norm !in CONJUNCTIONS + QUESTION_WORDS + "o") return true
        return next.norm != "mam" && !words[at].endsPart && (FAMILY.matches(next.norm) || isKnownName(next.clean))
    }

    /** Without "do" an unknown word is only a name when something says so: "napisz siema do tomka". */
    private fun provesName(word: Word, verb: Verb): Boolean {
        if (verb == Verb.CALL) return false
        val next = norm(at + 1)
        return word.capitalised || word.norm.endsWith("owi") || next in CONJUNCTIONS ||
            verb == Verb.ASK && (next in QUESTION_WORDS || next == "o")
    }
}

private val THIRD_TO_SECOND = mapOf(
    "przyjdzie" to "przyjdziesz", "przyjedzie" to "przyjedziesz", "idzie" to "idziesz", "jedzie" to "jedziesz",
    "ma" to "masz", "moze" to "mozesz", "bedzie" to "bedziesz", "chce" to "chcesz", "wie" to "wiesz",
    "robi" to "robisz", "jest" to "jestes", "wroci" to "wrocisz", "zdazy" to "zdazysz",
    "zadzwoni" to "zadzwonisz", "gra" to "grasz", "spi" to "spisz", "byl" to "byles", "byla" to "bylas",
)
private val MOVING = setOfWords("przyjdzie przyjedzie idzie jedzie bedzie wroci zadzwoni gra spi robi")
/** Which verbs still ask about the recipient after each question word: "co jest" and "jak idzie" don't. */
private val ASKABLE = mapOf(
    // "Byl" and "byla" may not fit the recipient's gender.
    "czy" to THIRD_TO_SECOND.keys - setOf("byl", "byla"),
    "kiedy" to MOVING + "ma",
    "ktorej" to MOVING,
    "gdzie" to MOVING + "jest",
    "co" to setOf("robi", "ma", "chce", "wie"),
    "jak" to setOf("przyjdzie", "przyjedzie", "wroci"),
    "ile" to setOf("ma", "chce", "gra", "spi"),
)
private val BEFORE_VERB = setOfWords("nie juz dzis dzisiaj jutro")
private val PREPOSITIONS = setOfWords("w we z ze na do od u o po za przed nad pod przy dla bez przez miedzy")
private val SAFE_AFTER_VERB = setOfWords(
    "juz dzis dzisiaj jutro pojutrze teraz zaraz pozniej potem wieczorem rano wczoraj tam tu tutaj tez jeszcze " +
        "sam sama razem minut min godzin godziny",
)
private val DETERMINERS = setOfWords("ten ta te tym tej tego pol")
/** "czy jest w porzadku" asks how things are. */
private val IMPERSONAL = setOfWords("porzadku wszystkim sprawie planie")
private val INFINITIVE = Regex("(?!(byc|padac|lac|nic|wiec|tysiac|miesiac)$).*([aeiy]|s|z)c")

private val THIRD_PRONOUNS = setOfWords(
    "mu jej jego jemu go niego niemu niej nim nia nich nimi im ich on ona ono oni one pan pani panu pana",
)
private val DOUBTFUL = THIRD_PRONOUNS + THIRD_TO_SECOND.keys + setOfWords(
    "zeby zebym zebys aby by niech maja sa powinien powinna powinno powinni musi zrobi napisze pisze",
)
private val CLAUSE_STARTS = setOfWords(
    "bo jak kiedy gdy gdyby zeby aby jesli jezeli i a ale oraz ze czy co kto gdzie ile wiec dopoki poki az " +
        "poniewaz gdyz dlatego zanim skoro choc chociaz albo lub ani",
)
private val PAST = Regex(".{2,}(lem|lam|lbym|labym)")
private val POLISH_PAST = Regex(".+ł(em|am|bym|abym)")
private val NOT_PAST = setOfWords("problem reklam islam szpitalem medalem stylem balem festiwalem krolem hotelem")
private val THIRD_PAST = Regex(".+[aiyugdksz]l[aoiy]?")
/** First person even when typed without Polish letters. */
private val FIRST_PERSON = setOfWords(
    "jestem mam wiem bede ide jade moge musze widze wroce spoznie przyjde przyjade pojde pojade wyjde wyjade " +
        "dojde dojade wejde zadzwonie czekam wracam kocham gram zagram umiem rozumiem mysle siedze spie lece lubie wole " +
        "skoncze zaczne kupie dam oddam sprawdze sprawdzam zobacze pytam przepraszam pozdrawiam tesknie zapomne " +
        "zostane jem zjem ucze wychodze przychodze wezme przyniose przywioze pomoge odbiore powiem odpowiem " +
        "dziekuje prosze zalatwie zdaze poczekam boje nienawidze " +
        "robie zrobie zycze koncze wyrobie ciesze odrabiam ogladam pamietam " +
        "jestesmy bedziemy idziemy jedziemy czekamy wracamy przyjdziemy przyjedziemy gramy musimy mozemy konczymy spotykamy",
)
/** The same as the third person once the last ę is typed as e. */
private val FIRST_PERSON_WITH_TAIL = setOfWords("napisze odpisze pisze chce wysle pokaze")
private val CLITICS = setOf("sie", "cie", "ci", "mi")
private val ADVERBS = setOfWords("juz jutro dzis dzisiaj zaraz troche chyba pewnie jednak")
/** "napisz mamie zyczenia" asks for something to be written or sent, it isn't the message. */
private val NOT_VERBATIM = setOfWords(
    "wiadomosc cos zyczenia przeprosiny podziekowania odpowiedz dluga krotka mila zdjecie zdjecia plik link " +
        "lokalizacje sms smsa zeby zebym zebys aby by to niech z od ode",
)
private val GREETINGS = setOfWords("siema siemka siemano czesc hej hejka elo witaj dobranoc hello hi")
private val GREETING = Regex("\\b(${GREETINGS.joinToString("|")}|dzien dobry|wszystkiego najlepszego|sto lat)\\b")
private val BEFORE_GREETING = setOfWords("no ok oj ej o a to tak nie dobra super dzieki")
/** Starts a message, so with a capital it still isn't a surname. */
private val NOT_SURNAMES = GREETINGS + NOT_NAMES + START_FILLERS + END_FILLERS + ADVERBS + FIRST_PERSON +
    setOfWords("sto wszystkiego tak super spoko milego gratulacje dziekujemy")
private val SURNAME = Regex(".+[sc]k(i|a|iego|iemu|im|iej)")
/** "bardzo mila wiadomosc": asks for a text. */
private val WANTED_TEXT = Regex("(wiadomosc|zyczeni|przeprosin|podziekowani|zaproszeni|usprawiedliwieni|pytani|tresc).*|wiersz|zart|tekst|slowo|cytuje")
private val ASKS = QUESTION_WORDS + setOfWords("dlaczego czemu skad dokad jaki jaka jakie ktory ktora ktore ktorej")
private val CONDITIONS = setOfWords("gdy jesli jezeli zanim")
private val TO_YOU = Regex(".*sz|.*scie|.{2,}l[ae]s|cie|ci|ciebie|tob.*|twoj.*|jestes|.+[aeiy]my|mam|moge|musze")
private val ORDERS = setOfWords("napisz odpisz wyslij przekaz powiedz zadzwon przedzwon spytaj zapytaj")
/** Dictated signs, second thoughts and app names, said to the assistant and not to the recipient. */
private val ASIDE = run {
    val app = "(na|przez|w|we|on|via) (mess?[ae]|insta|telegram|whats|signal|face|fejs|fb|discord|snap|tiktok|sms|mail|teams)\\w*"
    Regex("\\b(kropka|przecinek|wykrzyknik|znak zapytania|nowa linia|to znaczy|anuluj)\\b|" +
        "\\b(albo nie|nie ?wazne|koniec|wyslij|stop)$|^$app\\b|\\b$app$")
}
/** The style rule takes the dots out, which breaks it. */
private val LINK = Regex("""://|\S@\S|\w\.(pl|com|org|net|eu|io)\b""")
private val QUOTED = Regex("""^["„”“]([^"„”“]*)["”“]$""")
private const val POLISH_LETTERS = "ąćęłńóśźż"

private class DraftWriter(
    private val body: List<Word>,
    private val who: Who,
    private val isKnownName: (String) -> Boolean,
    private val asksToSend: Boolean,
) {
    private val norms = body.map { it.norm }
    private val hasPolishLetters = body.any { word -> word.raw.lowercase().any { it in POLISH_LETTERS } }

    fun write(verb: Verb): Draft = draft(verb).let { if (hasAside()) it.copy(sure = false) else it }

    private fun isName(word: String?) = word != null && (isKnownName(word) || Matching.isFirstName(word))

    private fun hasAside(): Boolean = ASIDE.containsMatchIn(norms.joinToString(" ")) ||
        body.any { LINK.containsMatchIn(it.raw) } ||
        norms.indices.any { index ->
            val next = norms.getOrNull(index + 1)
            val afterNext = norms.getOrNull(index + 2)
            // "a do tomka czesc", "napisz do basi": a second command.
            next == "do" && (norms[index] in ORDERS && afterNext !in setOf("mnie", "nas") ||
                norms[index] in setOf("i", "a", "oraz") && isName(afterNext)) ||
                norms[index] in ORDERS && isName(next)
        }

    private fun draft(verb: Verb): Draft {
        val first = body[0].norm
        return when {
            verb == Verb.ASK || first == "czy" -> {
                val question = question()
                if (verb == Verb.SAY) question.copy(sure = false) else question
            }
            first == "ze" || first == "iz" -> statement(body.drop(1))
            else -> Draft(style(body).replace(QUOTED, "$1"), isVerbatim(verb))
        }
    }

    private fun style(words: List<Word>) = MessageStyle.apply(words.joinToString(" ") { it.raw })

    private fun isVerbatim(verb: Verb): Boolean {
        val asks = norms[0] in ASKS || norms[0] in CONDITIONS || norms.getOrNull(1) == "ktorej"
        val greeting = GREETING.find(norms.joinToString(" "))?.range?.first
        val beforeGreeting = greeting?.let { at -> norms.joinToString(" ").take(at).split(" ").count { it.isNotEmpty() } } ?: 0
        return when {
            asksToSend && greeting != 0 || verb == Verb.SAY && greeting != 0 && !hasMyVerb(body) -> false
            norms[0] in NOT_VERBATIM || norms[0] == "o" && !asks -> false
            // "po angielsku", then the text.
            norms[0] == "po" && norms.getOrNull(1)?.endsWith("sku") == true -> false
            // The rest of a name, or one more recipient.
            isName(norms[0]) || SURNAME.matches(norms[0]) -> false
            norms.all { it in setOf("teraz", "pozniej", "szybko", "prosze") } -> false
            // "jutro siema", "z klasy siema", "3 razy siema": the text only starts at the greeting.
            beforeGreeting in 1..5 && norms.take(beforeGreeting).any { it !in BEFORE_GREETING } && !hasMyVerb(body.take(beforeGreeting)) -> false
            norms.take(4).withIndex().any { (at, word) -> WANTED_TEXT.matches(word) && norms.getOrNull(at - 1) != "za" } && !hasMyVerb(body) -> false
            asks && (verb == Verb.SAY || norms.any { it in THIRD_TO_SECOND || it in THIRD_PRONOUNS } || !isToRecipient()) -> false
            // "idzie jutro do szkoly?" without its "czy".
            norms[0] in THIRD_TO_SECOND || norms.last() in THIRD_TO_SECOND && norms.any { it in ASKS } -> false
            // "tomka kowalskiego ze": part of the name may have ended up here.
            norms.drop(1).take(3).any { it in setOf("ze", "czy", "zeby") } -> false
            else -> style(body).isNotEmpty()
        }
    }

    /** "co lubi" and "jak bede w domu" are about the recipient or about when to write. */
    private fun isToRecipient() = norms.any { TO_YOU.matches(it) } ||
        norms.getOrNull(1).let { it != null && (it in setOf("tam", "slychac", "nowego") || INFINITIVE.matches(it)) }

    private fun hasMyVerb(words: List<Word>) = words.indices.any { isFirstPerson(words[it], words.getOrNull(it - 1)) }

    // --- "ze sie spoznie" ---

    private fun statement(words: List<Word>): Draft {
        if (words.isEmpty()) return Draft("", false)
        if (words.singleOrNull()?.norm in setOf("tak", "nie", "ok", "okej")) return Draft(style(words), true)
        val clitics = words.takeWhile { it.norm in CLITICS && !it.endsPart }
        val rest = words.drop(clitics.size)
        val safe = words.none(::refersToThird) && everyClauseIsMine(words)
        if (clitics.isEmpty() || rest.isEmpty()) return Draft(style(words), safe && rest.isNotEmpty())

        val count = if (rest[0].norm == "nie" && rest.size > 1) 2 else 1
        val front = rest.take(count)
        val movable = isFirstPerson(front.last(), rest.getOrNull(count - 2)) || count == 1 && front[0].norm in ADVERBS
        val text = style(front.map { Word(it.raw.trimEnd(',', '.')) } + clitics + rest.drop(count))
        // "ze sie w domu ucze" can't be reordered this simply.
        return if (movable) Draft(text, safe) else Draft(style(words), false)
    }

    private fun refersToThird(word: Word): Boolean {
        val named = (who as? Who.Named)?.let { Names.normalize(it.spoken) }
        return when {
            isFirstPerson(word, null) -> false
            word.norm in DOUBTFUL || THIRD_PAST.matches(word.norm) -> true
            // "ją" typed without its tail looks like "I".
            word.norm == "ja" -> !hasPolishLetters || word.clean.lowercase() != "ja"
            named == null -> false
            else -> word.norm.take(3) == named.take(3) && isKnownName(word.clean)
        }
    }

    private fun isFirstPerson(word: Word, before: Word?): Boolean {
        val polish = word.clean.lowercase()
        return when {
            word.norm == "gram" && before?.norm?.toIntOrNull() != null -> false
            word.norm in FIRST_PERSON -> true
            polish.endsWith("ę") -> word.norm in FIRST_PERSON_WITH_TAIL || polish.endsWith("uję")
            // "z szefem działem": a noun, not a verb.
            before?.norm in PREPOSITIONS || word.norm in NOT_PAST -> false
            hasPolishLetters -> POLISH_PAST.matches(polish)
            else -> PAST.matches(word.norm)
        }
    }

    /** Each part of the sentence needs its own "I" verb, else its subject may be the recipient. */
    private fun everyClauseIsMine(words: List<Word>): Boolean {
        if (words[0].norm in CLAUSE_STARTS) return false
        val clauses = mutableListOf(mutableListOf<Word>())
        words.forEachIndexed { index, word ->
            val starts = word.norm in CLAUSE_STARTS || word.norm.startsWith("ktor") || word.norm == "to" && clauses.size > 1
            if (index > 0 && (starts || words[index - 1].endsPart)) clauses += mutableListOf<Word>()
            clauses.last() += word
        }
        return clauses.all(::hasMyVerb)
    }

    // --- "czy przyjdzie" ---

    private fun question(): Draft {
        val asksYesNo = body[0].norm == "czy"
        val words = if (asksYesNo) body.drop(1) else body
        if (words.isEmpty()) return Draft("", false)
        // "o prace domowa": a topic, not a question.
        if (words[0].norm == "o" && words.getOrNull(1)?.norm != "ktorej") return Draft(style(words), false)

        val questionWord = when {
            asksYesNo -> "czy"
            words[0].norm == "o" -> "ktorej"
            else -> words[0].norm
        }
        var verbAt = if (asksYesNo) 0 else if (questionWord == "ktorej") 2 else 1
        while (words.getOrNull(verbAt)?.norm in BEFORE_VERB) verbAt++
        val verb = words.getOrNull(verbAt)
        val second = verb?.let { THIRD_TO_SECOND[it.norm] }
        val sure = second != null && verb.norm in ASKABLE[questionWord].orEmpty() &&
            !verb.clean.endsWith("ę", ignoreCase = true) &&
            !(verb.norm == "ma" && words.getOrNull(verbAt - 1)?.norm == "nie") &&
            words.dropLast(1).none { it.endsPart } &&
            isAboutRecipient(verb.norm, words.drop(verbAt + 1).map { it.norm })
        if (!sure) return Draft(asQuestion(style(words)), false)
        val text = words.mapIndexed { index, word -> if (index == verbAt) second else word.raw }
        return Draft(asQuestion(MessageStyle.apply(text.joinToString(" "))), true)
    }

    private fun asQuestion(text: String) =
        text.trimEnd('?', '!', ' ').let { if (it.isEmpty()) "" else "$it?" }

    /** False when another subject may follow the verb: "czy bedzie obiad", "czy przyjdzie basia". */
    private fun isAboutRecipient(verb: String, after: List<String>): Boolean {
        val wants = verb == "moze" || verb == "chce"
        var index = 0
        while (index < after.size) {
            val word = after[index++]
            when {
                word in SAFE_AFTER_VERB -> Unit
                verb == "ma" && word in setOf("czas", "ochote") -> Unit
                wants && (word == "sie" || INFINITIVE.matches(word)) -> Unit
                word in PREPOSITIONS -> {
                    if (after.getOrNull(index) in DETERMINERS) index++
                    val noun = after.getOrNull(index++) ?: return false
                    if (noun.isEmpty() || noun in THIRD_PRONOUNS + CLAUSE_STARTS + IMPERSONAL) return false
                }
                else -> return false
            }
        }
        return true
    }
}

object Matching {
    private const val DAY = 24 * 60 * 60 * 1000L
    private val FORMAL = mapOf(
        "adas" to "adam", "aga" to "agnieszka", "ania" to "anna", "antek" to "antoni", "asia" to "joanna",
        "bartek" to "bartosz bartlomiej", "basia" to "barbara", "ela" to "elzbieta", "franek" to "franciszek",
        "gosia" to "malgorzata", "grzesiek" to "grzegorz", "hania" to "hanna", "igorek" to "igor", "iza" to "izabela",
        "janek" to "jan", "jas" to "jan", "jedrek" to "andrzej", "jurek" to "jerzy", "kamilek" to "kamil",
        "kasia" to "katarzyna", "krysia" to "krystyna", "krzys" to "krzysztof", "krzysiek" to "krzysztof",
        "kuba" to "jakub", "leszek" to "lech", "maciek" to "maciej", "magda" to "magdalena", "marysia" to "maria",
        "mati" to "mateusz", "michas" to "michal", "natalka" to "natalia", "ola" to "aleksandra",
        "olek" to "aleksander", "pawelek" to "pawel", "piotrek" to "piotr", "stas" to "stanislaw",
        "staszek" to "stanislaw", "szymek" to "szymon", "tadek" to "tadeusz", "tomek" to "tomasz",
        "tymek" to "tymon tymoteusz", "ula" to "urszula", "wojtek" to "wojciech", "zbyszek" to "zbigniew",
        "zosia" to "zofia", "zuzia" to "zuzanna",
    ).mapValues { it.value.split(" ") }

    private val PARTNERS = setOfWords("mama mamusia tata tatus brat siostra maz zona syn corka mom mum dad brother sister")
    private val RELATIVES = PARTNERS + setOfWords("babcia dziadek ciocia wujek kuzyn kuzynka szef szefowa")

    fun isFirstName(word: String) = (FORMAL.keys + FORMAL.values.flatten()).any { Names.matches(word, it) }

    /** "Mama Tomka" is neither Tomek nor the user's own mother. */
    private fun isSomeoneElses(names: List<String>, title: String): Boolean {
        val words = setOfWords(Names.normalize(title))
        return names.filter { Names.matchesTitle(it, title) }.all { name ->
            val meant = Names.meantWords(name, title)
            (words - meant).any { it in RELATIVES } || meant != words && meant.all { it in PARTNERS }
        }
    }

    fun people(spoken: String, people: List<Person>): List<Person> =
        people.filter { person -> person.names.any { Names.matches(spoken, it) } }

    fun chat(spoken: String, person: Person?, platform: Platform?, chats: List<Chat>, now: Long): ChatMatch {
        val names = person?.names ?: listOf(spoken)
        val wanted = platform ?: person?.platform
        val direct = chats
            .filter { it.oneToOne && (wanted == null || wanted.matches(it.protocol)) }
            .distinctBy { it.roomId }
            .sortedByDescending { it.lastActivity }
        fun named(names: List<String>) = direct.filter { chat -> names.any { Names.matchesTitle(it, chat.title) } }

        val fitting = named(names)
        if (fitting.isEmpty()) return ChatMatch.Unsure(named(names.flatMap(::formalNames)))
        val newest = fitting[0]
        // Being newer only decides between people with the same name, not between Kamil and Kamila.
        val sameName = fitting.all { chat ->
            names.all { name ->
                val meant = Names.meantWords(name, chat.title)
                meant.isEmpty() || Names.meantWords(name, newest.title).let { it.isEmpty() || it == meant }
            }
        }
        val clear = fitting.size == 1 || sameName && isClearlyNewer(newest, fitting[1], now)
        return if (clear && !isSomeoneElses(names, newest.title)) ChatMatch.Found(newest) else ChatMatch.Unsure(fitting)
    }

    private fun isClearlyNewer(newest: Chat, second: Chat, now: Long): Boolean {
        val age = (now - newest.lastActivity).coerceAtLeast(0)
        val secondAge = (now - second.lastActivity).coerceAtLeast(0)
        return secondAge - age >= 14 * DAY && secondAge >= 3 * age
    }

    /** "tomka kowalskiego" to "tomasz kowalskiego". */
    private fun formalNames(name: String): List<String> {
        val words = Names.normalize(name).split(" ")
        return words.indices.flatMap { index ->
            FORMAL.filterKeys { Names.matches(words[index], it) }.values.flatten()
                .map { formal -> words.toMutableList().also { it[index] = formal }.joinToString(" ") }
        }
    }

    fun phones(names: List<String>, phones: List<Phone>): List<Phone> =
        phones.filter { phone -> names.any { Names.matchesTitle(it, phone.contactName) } }
            .distinctBy { sameNumberKey(it.number) }
            // A single one is called without asking.
            .let { if (it.size == 1 && isSomeoneElses(names, it[0].contactName)) emptyList() else it }

    private fun sameNumberKey(number: String): String {
        val digits = number.filter { it.isDigit() }.removePrefix("00").ifEmpty { return number }
        return if (digits.length == 11) digits.removePrefix("48") else digits
    }
}
