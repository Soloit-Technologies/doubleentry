package com.soloit.doubleentry.ui.assets

import com.soloit.doubleentry.data.WriteoffChanges
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetEditConfirmationTest {
    private fun message(changed: Int = 0, added: Int = 0, removed: Int = 0) = WriteoffChanges(changed, added, removed).confirmationMessage()

    @Test
    fun namesEachKindOfChange() {
        assertEquals(
            "This will change 3, add 2 and delete 1 depreciation transactions in past months, so reports for those months will change too.",
            message(changed = 3, added = 2, removed = 1),
        )
        assertEquals(
            "This will change 3 and add 2 depreciation transactions in past months, so reports for those months will change too.",
            message(changed = 3, added = 2),
        )
    }

    @Test
    fun usesTheSingularForOneTransaction() {
        assertEquals(
            "This will delete 1 depreciation transaction in past months, so reports for those months will change too.",
            message(removed = 1),
        )
    }
}
