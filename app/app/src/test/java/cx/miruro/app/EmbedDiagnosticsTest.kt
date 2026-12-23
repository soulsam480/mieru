package cx.miruro.app

import cx.miruro.app.data.embed.FrameDiagnosticLog
import cx.miruro.app.data.embed.diagnosticLabel
import cx.miruro.app.data.embed.frameDiagnosticUrl
import cx.miruro.app.data.embed.optionDiagnosticLine
import cx.miruro.app.data.embed.urlShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bounded, query-free diagnostics for slow viduki /4 iframe players. */
class EmbedDiagnosticsTest {

    @Test
    fun url_shape_strips_query_fragment_and_tokens() {
        assertEquals(
            "https://cdn.example/embed/movie/1",
            urlShape("https://cdn.example/embed/movie/1?token=secret#frag")
        )
        assertEquals(
            "https://www.viduki.net/api/b/movie/155",
            urlShape("https://www.viduki.net/api/b/movie/155?multiLang=0")
        )
        assertNull(urlShape("/relative/path"))
        assertNull(urlShape("javascript:void(0)"))
        assertNull(urlShape("data:text/plain,hi"))
    }

    @Test
    fun frame_diagnostic_url_filters_static_assets_and_keeps_extensionless_requests() {
        assertNull(frameDiagnosticUrl("https://cdn.example/app.js?v=1"))
        assertNull(frameDiagnosticUrl("https://cdn.example/style.css"))
        assertNull(frameDiagnosticUrl("https://cdn.example/poster.png?x=1"))
        assertEquals(
            "https://embed.example/player/abc",
            frameDiagnosticUrl("https://embed.example/player/abc?token=secret")
        )
        assertEquals(
            "https://api.example/v1/play",
            frameDiagnosticUrl("https://api.example/v1/play?t=token")
        )
        assertEquals(
            "https://cdn.example/stream",
            frameDiagnosticUrl("https://cdn.example/stream?x=1")
        )
    }

    @Test
    fun frame_log_is_deduped_and_bounded() {
        val log = FrameDiagnosticLog(limit = 2)

        assertEquals(
            "https://a.example/embed/1",
            log.record("https://a.example/embed/1?token=one")
        )
        assertNull(
            "query changes must not produce a second line",
            log.record("https://a.example/embed/1?token=two")
        )
        assertEquals(
            "https://b.example/embed/2",
            log.record("https://b.example/embed/2")
        )
        assertNull("the limit is hard", log.record("https://c.example/embed/3"))
        assertNull(log.record("https://a.example/app.js"))
    }

    @Test
    fun option_diagnostic_line_has_label_and_host_path_without_query() {
        val line = optionDiagnosticLine(0, "Leon", "https://server.example/embed/1?token=secret")

        assertTrue(line.contains("index=0"))
        assertTrue(line.contains("label=Leon"))
        assertTrue(line.contains("target=https://server.example/embed/1"))
        assertFalse(line.contains("secret"))
        assertEquals(
            "premium option index=1 label=option-2 target=unknown",
            optionDiagnosticLine(1, "", null)
        )
    }

    @Test
    fun diagnostic_label_normalizes_whitespace_and_truncates() {
        assertEquals("Leon", diagnosticLabel("  Leon\n"))
        assertEquals("a b", diagnosticLabel("a\tb"))
        assertEquals(48, diagnosticLabel("x".repeat(100)).length)
        assertEquals("", diagnosticLabel(null))
    }
}
