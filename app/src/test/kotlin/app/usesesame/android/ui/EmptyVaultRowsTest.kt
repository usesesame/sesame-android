package app.usesesame.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class EmptyVaultRowsTest {
    @Test
    fun autofillAppearsWhenSesameIsNotTheAutofillService() {
        assertEquals(
            listOf(
                EmptyVaultRow.AddLogin,
                EmptyVaultRow.Import,
                EmptyVaultRow.Autofill,
                EmptyVaultRow.Sync,
            ),
            emptyVaultRows(autofillSelected = false),
        )
    }

    @Test
    fun autofillDisappearsWhenSesameIsTheAutofillService() {
        assertEquals(
            listOf(
                EmptyVaultRow.AddLogin,
                EmptyVaultRow.Import,
                EmptyVaultRow.Sync,
            ),
            emptyVaultRows(autofillSelected = true),
        )
    }
}
