package cx.miruro.app

import cx.miruro.app.data.embed.EmbedDomPolicy
import cx.miruro.app.data.embed.ServerOption
import cx.miruro.app.data.embed.ServerSelect
import org.junit.Assert.assertEquals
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
}
