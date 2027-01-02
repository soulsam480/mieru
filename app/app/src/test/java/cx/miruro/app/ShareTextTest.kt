package cx.miruro.app

import cx.miruro.app.ui.components.MIERU_RELEASES_URL
import cx.miruro.app.ui.components.shareAppText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextTest {

    @Test
    fun app_share_message_points_at_the_latest_release_page() {
        assertEquals(
            "https://github.com/soulsam480/mieru/releases/latest",
            MIERU_RELEASES_URL
        )
        val text = shareAppText()
        assertTrue(text.contains(MIERU_RELEASES_URL))
        assertTrue(text.contains("Mieru"))
    }
}
