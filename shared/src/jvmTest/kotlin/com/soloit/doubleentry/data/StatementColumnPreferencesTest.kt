package com.soloit.doubleentry.data

import com.soloit.doubleentry.domain.StatementColumns
import com.soloit.doubleentry.platform.MemoryKeyValueStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatementColumnPreferencesTest {
    private val stores = MemoryKeyValueStores()
    private val preferences = AppPreferences(stores)
    private val detected = StatementColumns(date = 0, text = 1, amount = 2, direction = 3)

    @Test
    fun savedColumnsWinOverTheDetectedOnes() {
        for (saved in listOf(detected.copy(text = 4), detected.copy(direction = null, reversed = true))) {
            preferences.setStatementColumns("a", "date|text", saved)
            assertEquals(saved, preferences.statementColumns("a", "date|text", detected))
        }
        assertNull(preferences.statementColumns("a", "other", detected))
    }

    @Test
    fun columnsSavedByOlderVersionsGetTheDetectedMarkerColumn() {
        stores.open("statementImport").edit {
            putString("a.signature", "date|text")
            putString("a.columns", "0,4,2,,,,1")
        }
        assertEquals(detected.copy(text = 4), preferences.statementColumns("a", "date|text", detected))
        assertEquals(
            StatementColumns(date = 0, text = 4, amount = 2, reversed = true),
            preferences.statementColumns("a", "date|text", detected.copy(direction = null)),
        )
    }
}
