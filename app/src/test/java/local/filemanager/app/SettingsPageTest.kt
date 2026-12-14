package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPageTest {
    @Test
    fun どの画面も戻り続けると最初の画面に着く() {
        for (page in SettingsPage.entries) {
            var p = page
            repeat(3) { p = p.parent }
            assertEquals(page.name, SettingsPage.MAIN, p)
        }
    }

    @Test
    fun このアプリについての中の画面は戻るとそこに帰る() {
        for (page in listOf(SettingsPage.FORMATS, SettingsPage.LICENSES, SettingsPage.DEVELOPER)) {
            assertEquals(SettingsPage.ABOUT, page.parent)
        }
        assertEquals(SettingsPage.MAIN, SettingsPage.LIST.parent)
    }
}
