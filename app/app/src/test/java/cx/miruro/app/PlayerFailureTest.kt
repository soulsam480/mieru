package cx.miruro.app

import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import cx.miruro.app.ui.player.PlayerSourceFallback
import cx.miruro.app.ui.player.playbackErrorUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Player source-failure fallback loop guard and error UI decisions, without ExoPlayer. */
class PlayerFailureTest {

    private fun option(label: String) = StreamOption(
        track = "embed",
        label = label,
        stream =
            ResolvedStream(
                url = "https://cdn.example/$label.m3u8",
                mimeHint = "hls",
                headers = emptyMap(),
                subtitles = emptyList(),
                provider = label,
                server = ""
            )
    )

    @Test
    fun fallback_cycles_to_next_unfailed_option_and_stops_when_all_fail() {
        val options = listOf(option("A"), option("B"), option("C"))
        val fallback = PlayerSourceFallback()

        assertEquals(1, fallback.afterFailure(options, 0))
        assertEquals(2, fallback.afterFailure(options, 1))
        assertNull("all options failed, fallback must stop", fallback.afterFailure(options, 2))

        val wrapping = PlayerSourceFallback()
        assertEquals(0, wrapping.afterFailure(options, 2))
        assertEquals(1, wrapping.afterFailure(options, 0))
    }

    @Test
    fun fallback_skips_failed_sources_and_handles_single_or_empty_lists() {
        val options = listOf(option("A"), option("B"), option("C"))
        val fallback = PlayerSourceFallback()

        assertEquals(2, fallback.afterFailure(options, 1))
        assertEquals(0, fallback.afterFailure(options, 2))
        assertNull(fallback.afterFailure(options, 0))

        assertNull(PlayerSourceFallback().afterFailure(emptyList(), 0))
        assertNull(PlayerSourceFallback().afterFailure(listOf(option("A")), 0))
    }

    @Test
    fun reset_allows_a_manual_retry_to_cycle_again() {
        val options = listOf(option("A"), option("B"), option("C"))
        val fallback = PlayerSourceFallback()
        fallback.afterFailure(options, 0)
        fallback.afterFailure(options, 1)
        assertNull(fallback.afterFailure(options, 2))

        fallback.reset()

        assertEquals(1, fallback.afterFailure(options, 0))
    }

    @Test
    fun playback_failure_ui_shows_for_non_null_stream_and_offers_actions() {
        val direct =
            playbackErrorUi(
                stateError = null,
                controllerError = "ERROR_CODE_IO_BAD_HTTP_STATUS: Response code: 404",
                hasStream = true,
                optionCount = 3,
                isDirect = true
            )

        assertNotNull("a fatal error with a non-null stream must be visible", direct)
        val ui = direct!!
        assertEquals("ERROR_CODE_IO_BAD_HTTP_STATUS: Response code: 404", ui.message)
        assertTrue(ui.canRetry)
        assertTrue(ui.canChooseSource)

        val single =
            playbackErrorUi(
                stateError = null,
                controllerError = "boom",
                hasStream = true,
                optionCount = 1,
                isDirect = true
            )
        assertNotNull(single)
        val singleUi = single!!
        assertTrue(singleUi.canRetry)
        assertFalse(singleUi.canChooseSource)
        val catalogue =
            playbackErrorUi(
                stateError = "No playable stream for this episode",
                controllerError = null,
                hasStream = false,
                optionCount = 0,
                isDirect = false
            )
        assertNotNull(catalogue)
        val catalogueUi = catalogue!!
        assertEquals("No playable stream for this episode", catalogueUi.message)
        assertTrue(catalogueUi.canRetry)
        assertFalse(catalogueUi.canChooseSource)

        assertNull(playbackErrorUi(null, null, hasStream = true, optionCount = 3, isDirect = true))
        val directWithoutStream =
            playbackErrorUi(null, "boom", hasStream = false, optionCount = 0, isDirect = true)
        assertNotNull(directWithoutStream)
        assertFalse(directWithoutStream!!.canRetry)
        assertFalse(directWithoutStream.canChooseSource)
    }
}
