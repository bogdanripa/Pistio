package app.pistio.core

import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.WayEnd
import app.pistio.core.social.AliasScope
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import app.pistio.core.voice.VoiceIntent.*
import kotlin.test.Test
import kotlin.test.assertEquals

/** What Italian, Polish, French and German skiers say. The phrases the screens suggest must be among them. */
class SpokenRequestsTest {
    private val map = SampleResort.map()

    private fun ask(text: String, lang: Lang) = VoiceCommands.parse(text, map, Speech.of(lang), listOf("Ana Popescu", "Ursula"))
    private fun check(lang: Lang, vararg said: Pair<String, VoiceIntent>) {
        val wrong = said.mapNotNull { (t, want) -> ask(t, lang).let { c -> if (c.intent == want) null else "$t: ${c.intent}, not $want" } }
        assertEquals(emptyList(), wrong)
    }
    /** These go to slope 12 or the Fortini chairlift. */
    private fun goes(lang: Lang, twelve: List<String>, fortini: List<String>) {
        assertEquals(emptyList(), twelve.filter { ask(it, lang).let { c -> c.intent != NAVIGATE || c.way?.ref != "12" } })
        assertEquals(emptyList(), fortini.filter { ask(it, lang).let { c -> c.intent != NAVIGATE || c.way?.name != "Fortini" } })
    }
    private fun colours(lang: Lang, vararg said: Pair<String, Map<String, SlopeChoice>>) =
        said.forEach { (t, want) -> assertEquals(want, ask(t, lang).slopeChoices, t) }
    private fun teaches(lang: Lang, here: String, named: String) {
        ask(here, lang).let { assertEquals(listOf(TEACH_ALIAS, "N1", null), listOf(it.intent, it.aliasPhrase, it.way), here) }
        ask(named, lang).let { assertEquals(listOf(TEACH_ALIAS, "N1", "Fortini", AliasScope.GROUP), listOf(it.intent, it.aliasPhrase, it.way?.name, it.aliasScope), named) }
    }
    private fun ends(lang: Lang, top: String, bottom: String) {
        val way = map.ways.values.first { it.name == "Fortini" }
        val top12 = VoiceCommands.answerEnd(top, way, Speech.of(lang)); val bottom12 = VoiceCommands.answerEnd(bottom, way, Speech.of(lang))
        assertEquals(app.pistio.core.routing.WayEnds.coordinate(way, WayEnd.TOP), top12?.destination, top)
        assertEquals(app.pistio.core.routing.WayEnds.coordinate(way, WayEnd.BOTTOM), bottom12?.destination, bottom)
    }

    @Test fun italian() {
        goes(Lang.IT, listOf("portami alla pista 12", "Andiamo alla pista rossa 12", "pista 12", "vai in cima alla pista 12"),
            listOf("portami alla seggiovia Fortini", "dov'è la seggiovia Fortini", "voglio andare al Fortini"))
        check(Lang.IT, "dove sono tutti?" to GROUP_STATUS, "dove sono" to WHERE_AM_I, "dov'è Ana" to FIND_FRIEND, "dove sono i bagni" to FIND_TOILETS,
            "dove possiamo mangiare" to FIND_FOOD, "un caffè" to FIND_DRINK, "quanto manca" to ETA, "ferma la navigazione" to STOP_NAVIGATION, "ripeti" to REPEAT,
            "silenzio" to MUTE, "qual è l'impianto senza coda" to SHORTEST_QUEUE, "quanta coda c'è alla seggiovia Fortini" to LIFT_QUEUE,
            "è aperta la seggiovia Fortini" to IS_OPEN, "la seggiovia Fortini è aperta?" to IS_OPEN, "a che ora chiude la seggiovia Fortini" to IS_OPEN,
            "portami giù" to EASY_WAY_DOWN, "la discesa più facile" to EASY_WAY_DOWN, "evita la seggiovia Fortini" to AVOID_WAY, "evita questo impianto" to AVOID_WAY)
        colours(Lang.IT, "evita le piste nere" to mapOf("black" to SlopeChoice.AVOID), "niente nere" to mapOf("black" to SlopeChoice.AVOID),
            "preferisco le rosse alle nere" to mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID))
        teaches(Lang.IT, "chiama questo impianto N1", "N1 è la seggiovia Fortini per il gruppo")
        ends(Lang.IT, "in cima", "in fondo")
    }

    @Test fun polish() {
        goes(Lang.PL, listOf("prowadź na trasę 12", "Jedziemy na czerwoną trasę 12", "trasa 12", "prowadź na górę trasy 12"),
            listOf("prowadź do krzesełka Fortini", "gdzie jest krzesełko Fortini", "krzesełko Fortini"))
        check(Lang.PL, "gdzie są wszyscy?" to GROUP_STATUS, "gdzie jestem" to WHERE_AM_I, "gdzie jest Ana" to FIND_FRIEND, "gdzie są toalety" to FIND_TOILETS,
            "gdzie możemy zjeść" to FIND_FOOD, "gdzie napić się kawy" to FIND_DRINK, "ile jeszcze" to ETA, "zatrzymaj nawigację" to STOP_NAVIGATION, "powtórz" to REPEAT,
            "cicho" to MUTE, "gdzie jest najkrótsza kolejka" to SHORTEST_QUEUE, "jaka jest kolejka do krzesełka Fortini" to LIFT_QUEUE,
            "czy krzesełko Fortini jest otwarte" to IS_OPEN, "czy działa krzesełko Fortini" to IS_OPEN, "o której zamykają krzesełko Fortini" to IS_OPEN,
            "prowadź mnie na dół" to EASY_WAY_DOWN, "najłatwiejszy zjazd na dół" to EASY_WAY_DOWN, "omijaj krzesełko Fortini" to AVOID_WAY, "omijaj ten wyciąg" to AVOID_WAY)
        colours(Lang.PL, "omijaj czarne trasy" to mapOf("black" to SlopeChoice.AVOID), "bez czarnych" to mapOf("black" to SlopeChoice.AVOID),
            "wolę czerwone niż czarne" to mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID))
        teaches(Lang.PL, "nazwij ten wyciąg N1", "N1 to krzesełko Fortini dla grupy")
        ends(Lang.PL, "na górę", "na dół")
    }

    @Test fun french() {
        goes(Lang.FR, listOf("emmène-moi à la piste 12", "On va à la piste rouge 12", "piste 12", "emmène-moi en haut de la piste 12"),
            listOf("emmène-moi au télésiège Fortini", "où est le télésiège Fortini", "télésiège Fortini"))
        check(Lang.FR, "où est tout le monde ?" to GROUP_STATUS, "où suis-je" to WHERE_AM_I, "où est Ana" to FIND_FRIEND, "où sont les toilettes" to FIND_TOILETS,
            "où est-ce qu'on peut manger" to FIND_FOOD, "un café" to FIND_DRINK, "combien de temps encore" to ETA, "arrête la navigation" to STOP_NAVIGATION, "répète" to REPEAT,
            "silence" to MUTE, "où est la file la plus courte" to SHORTEST_QUEUE, "il y a combien d'attente au télésiège Fortini" to LIFT_QUEUE,
            "est-ce que le télésiège Fortini est ouvert" to IS_OPEN, "le télésiège Fortini est ouvert ?" to IS_OPEN, "à quelle heure ferme le télésiège Fortini" to IS_OPEN,
            "emmène-moi en bas" to EASY_WAY_DOWN, "la descente la plus facile" to EASY_WAY_DOWN, "évite le télésiège Fortini" to AVOID_WAY, "évite cette remontée" to AVOID_WAY)
        colours(Lang.FR, "évite les pistes noires" to mapOf("black" to SlopeChoice.AVOID), "pas de noires" to mapOf("black" to SlopeChoice.AVOID),
            "je préfère les rouges aux noires" to mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID))
        teaches(Lang.FR, "appelle cette remontée N1", "N1, c'est le télésiège Fortini pour le groupe")
        ends(Lang.FR, "en haut", "en bas")
    }

    @Test fun german() {
        goes(Lang.DE, listOf("bring mich zur Piste 12", "Wir fahren zur roten Piste 12", "Piste 12", "bring mich nach oben zur Piste 12"),
            listOf("bring mich zum Sessellift Fortini", "wo ist der Sessellift Fortini", "Sessellift Fortini"))
        check(Lang.DE, "wo sind alle?" to GROUP_STATUS, "wo bin ich" to WHERE_AM_I, "wo ist Ana" to FIND_FRIEND, "wo sind die Toiletten" to FIND_TOILETS,
            "wo können wir essen" to FIND_FOOD, "ein Bier" to FIND_DRINK, "wie lange noch" to ETA, "Navigation beenden" to STOP_NAVIGATION, "wiederholen" to REPEAT,
            "Ruhe" to MUTE, "wo ist die kürzeste Schlange" to SHORTEST_QUEUE, "wie lang ist die Schlange am Sessellift Fortini" to LIFT_QUEUE,
            "ist der Sessellift Fortini offen" to IS_OPEN, "läuft der Sessellift Fortini noch" to IS_OPEN, "wann schließt der Sessellift Fortini" to IS_OPEN,
            "bring mich runter" to EASY_WAY_DOWN, "der leichteste Weg runter" to EASY_WAY_DOWN, "meide den Sessellift Fortini" to AVOID_WAY, "diesen Lift meiden" to AVOID_WAY)
        colours(Lang.DE, "meide schwarze Pisten" to mapOf("black" to SlopeChoice.AVOID), "keine schwarzen" to mapOf("black" to SlopeChoice.AVOID),
            "lieber rote als schwarze" to mapOf("red" to SlopeChoice.ALLOW, "black" to SlopeChoice.PREFER_AVOID))
        teaches(Lang.DE, "nenn diesen Lift N1", "N1 ist der Sessellift Fortini für die Gruppe")
        ends(Lang.DE, "oben", "unten")
    }

    @Test fun yesAndNo() {
        for (yes in listOf("Sì, grazie", "tak", "oui", "d'accord", "ja bitte", "klar")) assertEquals(true, VoiceCommands.answerYesNo(yes), yes)
        for (no in listOf("nie", "non merci", "nein danke", "annulla")) assertEquals(false, VoiceCommands.answerYesNo(no), no)
    }
}
