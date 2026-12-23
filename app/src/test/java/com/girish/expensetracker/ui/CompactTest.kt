package com.girish.expensetracker.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CompactTest {
    @Test fun shortAmountsReadTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            for (l in listOf(Locale.ENGLISH, Locale.GERMANY, Locale.forLanguageTag("ar-EG-u-nu-arab"))) {
                Locale.setDefault(l)
                assertEquals("950", plainCompact(950_00))
                assertEquals("1.2k", plainCompact(1_200_00))
                assertEquals("2k", plainCompact(2_000_00))
                assertEquals("1.1L", plainCompact(1_10_000_00))
                assertEquals("−1L", plainCompact(-1_00_000_00))
            }
        } finally { Locale.setDefault(before) }
    }
}
