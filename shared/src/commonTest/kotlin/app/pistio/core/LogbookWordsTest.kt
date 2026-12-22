package app.pistio.core

import app.pistio.core.activity.DayStat
import app.pistio.core.activity.LogbookWords
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogbookWordsTest {
    private val en = Speech.EN
    private val ro = Speech(Lang.RO, null)

    @Test fun daysReadRightInBothLanguages() {
        assertEquals("1 day on snow", LogbookWords.daysOnSnow(1, en))
        assertEquals("12 days on snow", LogbookWords.daysOnSnow(12, en))
        assertEquals("1 zi pe zăpadă", LogbookWords.daysOnSnow(1, ro))
        assertEquals("19 zile pe zăpadă", LogbookWords.daysOnSnow(19, ro))
        assertEquals("20 de zile pe zăpadă", LogbookWords.daysOnSnow(20, ro))
        assertEquals("101 zile", LogbookWords.days(101, ro))
        assertEquals("0 coborâri", LogbookWords.runs(0, ro))
    }

    @Test fun everyStatHasAShortNameInBothLanguages() = DayStat.entries.forEach {
        for (sp in listOf(en, ro)) assertTrue(LogbookWords.stat(it, sp).length in 4..14, "$it: ${LogbookWords.stat(it, sp)}")
    }

    @Test fun theEmptyLogbookOnlySaysStartIsHereWhenItIs() {
        assertEquals("Go to START", LogbookWords.goToStart(en))
        assertTrue(LogbookWords.emptyText(false, en).startsWith("At the slopes"))
        assertTrue(LogbookWords.emptyText(true, ro).contains("START"))
    }
}
