package cord.kasane.desktop

import cord.kasane.desktop.ui.SystemTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemThemeTest {

    @Test
    fun `portal uint32 1 means dark`() {
        assertEquals(true, SystemTheme.parsePortalOutput("(<<uint32 1>>,)"))
    }

    @Test
    fun `portal uint32 2 means light`() {
        assertEquals(false, SystemTheme.parsePortalOutput("(<<uint32 2>>,)"))
    }

    @Test
    fun `portal uint32 0 means unspecified`() {
        assertNull(SystemTheme.parsePortalOutput("(<<uint32 0>>,)"))
    }

    @Test
    fun `garbage and errors yield unknown`() {
        assertNull(SystemTheme.parsePortalOutput(""))
        assertNull(SystemTheme.parsePortalOutput("Error: The name org.freedesktop.portal.Desktop was not provided"))
    }
}
