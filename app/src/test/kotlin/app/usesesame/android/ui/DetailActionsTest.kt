package app.usesesame.android.ui

import app.usesesame.android.vault.ItemKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailActionsTest {
    @Test
    fun everyItemKeepsTheReadingAndManagementCommands() {
        ItemKind.entries.forEach { kind ->
            val commands = detailCommands(kind)
            assertTrue("$kind lost favourite", DetailCommand.Favourite in commands)
            assertTrue("$kind lost move", DetailCommand.Move in commands)
            assertTrue("$kind lost history", DetailCommand.History in commands)
            assertTrue("$kind lost delete", DetailCommand.Delete in commands)
        }
    }

    @Test
    fun onlyDocumentsOfferTheAttachmentCommand() {
        assertTrue(DetailCommand.Attachments in detailCommands(ItemKind.Document))
        assertFalse(DetailCommand.Attachments in detailCommands(ItemKind.Login))
        assertFalse(DetailCommand.Attachments in detailCommands(ItemKind.CustomRecord))
    }
}
