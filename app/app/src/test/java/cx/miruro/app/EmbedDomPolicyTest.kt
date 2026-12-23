package cx.miruro.app

import cx.miruro.app.data.embed.EmbedDomPolicy
import cx.miruro.app.data.embed.OptionAttributionPolicy
import cx.miruro.app.data.embed.ServerOption
import cx.miruro.app.data.embed.ServerSelect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure policy helpers for embed-page server lists, without WebView or Robolectric. */
class EmbedDomPolicyTest {

    private val probeJson =
        """
        [
          {"index":0,"id":"qualitySelect","name":"quality","options":[
            {"index":0,"label":"Auto","value":"auto"},
            {"index":1,"label":"1080p","value":"1080"},
            {"index":2,"label":"720p","value":"720"}
          ]},
          {"index":1,"id":"serverSelect","name":"servers","options":[
            {"index":0,"label":"Vidfast","value":"https://vidfast.pro/embed/1"},
            {"index":2,"label":"","value":"https://viduki.net/1/embed/1"}
          ]}
        ]
        """
            .trimIndent()

    @Test
    fun probe_result_parses_selects_and_options() {
        val selects = EmbedDomPolicy.parseServerSelects(probeJson)

        assertEquals(2, selects.size)
        val quality = selects.first()
        assertEquals(0, quality.index)
        assertEquals("qualitySelect", quality.id)
        assertEquals(listOf("Auto", "1080p", "720p"), quality.options.map { it.label })
        val server = selects.last()
        assertEquals(1, server.index)
        assertEquals("serverSelect", server.id)
        assertEquals(2, server.options.size)
        assertEquals("https://viduki.net/1/embed/1", server.options.last().value)
    }

    @Test
    fun the_server_like_select_wins_over_a_larger_quality_select() {
        val chosen = EmbedDomPolicy.chooseServerSelect(EmbedDomPolicy.parseServerSelects(probeJson))

        assertEquals("serverSelect", chosen!!.id)
    }

    @Test
    fun option_labels_fall_back_to_value_or_server_number() {
        val select =
            ServerSelect(
                index = 1,
                id = "serverSelect",
                name = "",
                options =
                    listOf(
                        ServerOption(0, "Nova", "n1"),
                        ServerOption(1, "", "https://cdn.example/embed"),
                        ServerOption(2, "", "other")
                    )
            )

        assertEquals("Nova", EmbedDomPolicy.optionLabel(select, select.options[0]))
        assertEquals("Server 2", EmbedDomPolicy.optionLabel(select, select.options[1]))
        assertEquals("other", EmbedDomPolicy.optionLabel(select, select.options[2]))
    }

    @Test
    fun select_option_js_targets_the_right_select_and_option_and_fires_events() {
        val js = EmbedDomPolicy.selectOptionJs(selectIndex = 1, optionIndex = 2)

        assertTrue(js.contains("querySelectorAll('select')[1]"))
        assertTrue(js.contains("options[2]"))
        assertTrue(js.contains("new Event('change'"))
        assertTrue(js.contains("frame.src=src"))
        assertTrue(
            EmbedDomPolicy.PROBE_SERVER_SELECTS_JS.contains("server|source|embed|mirror")
        )
    }

    @Test
    fun malformed_or_empty_probe_results_are_ignored() {
        assertTrue(EmbedDomPolicy.parseServerSelects(null).isEmpty())
        assertTrue(EmbedDomPolicy.parseServerSelects("").isEmpty())
        assertTrue(EmbedDomPolicy.parseServerSelects("null").isEmpty())
        assertTrue(EmbedDomPolicy.parseServerSelects("[]").isEmpty())
        assertTrue(EmbedDomPolicy.parseServerSelects("not json").isEmpty())
        assertNull(EmbedDomPolicy.chooseServerSelect(emptyList()))
        assertTrue(EmbedDomPolicy.parseServerSelects("[{}]").isEmpty())
    }

    @Test
    fun class_name_is_parsed_and_ranks_a_server_select_above_a_larger_url_select() {
        val json =
            """
            [
              {"index":0,"id":"","name":"","className":"quality-list","options":[
                {"index":0,"label":"1080p","value":"https://cdn.example/1080.m3u8"},
                {"index":1,"label":"720p","value":"https://cdn.example/720.m3u8"},
                {"index":2,"label":"360p","value":"https://cdn.example/360.m3u8"}
              ]},
              {"index":1,"id":"","name":"","className":"serverSelect","options":[
                {"index":0,"label":"Nova","value":"n1"}
              ]}
            ]
            """
                .trimIndent()

        val selects = EmbedDomPolicy.parseServerSelects(json)
        assertEquals("serverSelect", selects[1].className)
        assertEquals(1, EmbedDomPolicy.chooseServerSelect(selects)!!.index)
    }

    @Test
    fun attribution_waits_for_a_quiet_window_bounded_by_max_wait() {
        val policy = OptionAttributionPolicy()
        assertEquals(250L, policy.onPlaylist(1_000L))
        assertFalse(policy.shouldAdvance(1_100L))
        assertEquals(250L, policy.onPlaylist(1_100L))
        assertFalse(policy.shouldAdvance(1_300L))
        assertTrue(policy.shouldAdvance(1_350L))

        policy.reset()
        assertEquals(250L, policy.onPlaylist(2_000L))
        for (at in 2_100L..2_900L step 100L) {
            policy.onPlaylist(at)
        }
        assertTrue(
            "repeated requests must not postpone past max wait",
            policy.shouldAdvance(2_900L)
        )

        policy.reset()
        assertFalse(policy.shouldAdvance(3_000L))
    }

    @Test
    fun safe_play_policy_targets_play_controls_only() {
        assertTrue(EmbedDomPolicy.isSafePlayControl("Play", "jw-display-icon-display"))
        assertTrue(EmbedDomPolicy.isSafePlayControl("", "vjs-big-play-button"))
        assertTrue(EmbedDomPolicy.isSafePlayControl("Play video", "btn play"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Close", "btn-close"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Accept cookies", "consent"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Play next episode", "play-next"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Server 1", "server-button"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Pause", "play-pause"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("", "display-icon"))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Play", "play-button", visible = false))
        assertFalse(EmbedDomPolicy.isSafePlayControl("Play", "play-button", tag = "video"))
    }

    @Test
    fun playback_nudge_js_has_no_arbitrary_button_click() {
        val js = EmbedDomPolicy.playbackNudgeJs()

        assertTrue(js.contains("doc.querySelectorAll('video')"))
        assertTrue(js.contains("contentDocument"))
        assertTrue(js.contains("deny.test(meta)"))
        assertTrue(js.contains("!play.test(meta)"))
        assertFalse(js.contains("[class*=play],[aria-label*=lay],button"))
        assertFalse(js.contains("querySelector('button')"))
        assertEquals(js, EmbedDomPolicy.PLAYBACK_NUDGE_JS)
    }

    @Test
    fun frame_src_js_and_parse_handle_webview_json_results() {
        assertTrue(EmbedDomPolicy.FRAME_SRC_JS.contains("iframe#target"))
        assertEquals(
            "https://embed.example/player/1?token=x",
            EmbedDomPolicy.parseFrameSrc("\"https://embed.example/player/1?token=x\"")
        )
        assertNull(EmbedDomPolicy.parseFrameSrc(null))
        assertNull(EmbedDomPolicy.parseFrameSrc(""))
        assertNull(EmbedDomPolicy.parseFrameSrc("null"))
        assertNull(EmbedDomPolicy.parseFrameSrc("\"about:blank\""))
    }
}
