package cx.miruro.app

import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.data.embed.bestMatchingOptionIndex
import cx.miruro.app.data.embed.chooseCachedHit
import cx.miruro.app.data.embed.orderCachedSources
import cx.miruro.app.data.oneshows.EmbedProvider
import cx.miruro.app.ui.media.orderEmbedProviders
import cx.miruro.app.ui.media.orderMirrors
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stable provider/server/quality matching and preferred ordering for sources and providers. */
class SourceSelectorTest {

    private fun embed(
        provider: String,
        server: String = "",
        providerId: String = "",
        quality: String = "",
        url: String = "https://cdn.example/episode-1.m3u8"
    ) = ResolvedEmbed(
        url = url,
        headers = emptyMap(),
        provider = provider,
        server = server,
        providerId = providerId,
        quality = quality
    )

    private fun stream(
        provider: String,
        server: String = "",
        providerId: String = "",
        quality: String = "",
        url: String = "https://cdn.example/episode-1.m3u8"
    ) = embed(provider, server, providerId, quality, url).asStream()

    private fun option(
        provider: String,
        server: String = "",
        providerId: String = "",
        quality: String = "",
        url: String = "https://cdn.example/$provider-$server.m3u8"
    ) = StreamOption(
        track = "embed",
        label = provider,
        stream = stream(provider, server, providerId, quality, url)
    )

    private fun cached(
        label: String,
        provider: String,
        server: String,
        healthy: Boolean
    ): Pair<SourceStream, Boolean> = SourceStream(
        label = label,
        stream = embed(provider, server),
        origin = "https://mirror.example/$label"
    ) to healthy

    @Test
    fun extracts_provider_server_and_quality_from_display_and_fields() {
        val main6 = SourceSelector.from(stream("Main 6 · Dcloud", server = "dcloud"))
        assertEquals("main6", main6.providerKey)
        assertEquals("dcloud", main6.serverKey)
        assertEquals("", main6.quality)

        val main5 = SourceSelector.from(embed("Main 5 · Atlas", server = "Atlas"))
        assertEquals("main5", main5.providerKey)
        assertEquals("atlas", main5.serverKey)

        val main1 =
            SourceSelector.from(embed("Main 1 · Miami · 720p", server = "Miami", quality = "720p"))
        assertEquals("main1", main1.providerKey)
        assertEquals("miami", main1.serverKey)
        assertEquals("720p", main1.quality)

        val fromId = SourceSelector.from(
            embed("Main 5 · Atlas", server = "Atlas", providerId = "MAIN_5")
        )
        assertEquals(fromId, main5)
        assertEquals(
            "quality trailing in the display label is a fallback",
            "720p",
            SourceSelector.from(embed("Main 1 · Miami · 720p", server = "Miami")).quality
        )
    }

    @Test
    fun matches_across_episode_urls_and_provider_id_or_label_aliases() {
        val selector =
            SourceSelector.from(embed("Main 6 · Dcloud", server = "dcloud", providerId = "MAIN_6"))
        val nextEpisode =
            embed(
                "Main 6 · Dcloud",
                server = "dcloud",
                providerId = "MAIN_6",
                url = "https://cdn.example/episode-2.m3u8"
            )

        assertTrue(selector.matches(nextEpisode))
        assertFalse(
            selector.matches(embed("Main 6 · Atlas", server = "Atlas", providerId = "MAIN_6"))
        )
        assertFalse(
            selector.matches(embed("Main 5 · Dcloud", server = "dcloud", providerId = "MAIN_5"))
        )

        val labelSelector = SourceSelector.from(embed("Main 6 · Dcloud", server = "dcloud"))
        assertTrue(
            "label and id aliases must match each other",
            labelSelector.matches(nextEpisode)
        )
        assertTrue(selector.matches(embed("Main 6 · Dcloud", server = "dcloud")))
    }

    @Test
    fun blank_server_normalizes_to_embed_for_provider_level_sources() {
        val selector = SourceSelector.from(embed("Main 3", server = ""))

        assertEquals("embed", selector.serverKey)
        assertTrue(selector.matches(embed("Main 3", server = "")))
        assertFalse(selector.matches(embed("Main 3 · Nova", server = "Nova")))
        assertTrue(
            selector.matchesProvider(MirrorSource("Main 3", "https://mirror/3", id = "MAIN_3"))
        )
        assertTrue(selector.matchesProvider(MirrorSource("Main 3", "https://mirror/3")))
        assertFalse(
            selector.matchesProvider(MirrorSource("Main 4", "https://mirror/4", id = "MAIN_4"))
        )
    }

    @Test
    fun synthetic_blank_server_webview_labels_do_not_become_server_keys() {
        val selector = SourceSelector.from(embed("Main 1 · Stream 2", server = ""))

        assertEquals("main1", selector.providerKey)
        assertEquals("embed", selector.serverKey)
        assertTrue(selector.matches(embed("Main 1", server = "")))
        assertFalse(
            "synthetic Stream 2 is not a real inner server",
            selector.matches(embed("Main 1", server = "Stream 2"))
        )
        assertTrue(
            selector.matchesProvider(MirrorSource("Main 1", "https://mirror/1", id = "MAIN_1"))
        )
    }

    @Test
    fun quality_is_a_tie_break_not_identity() {
        val selector =
            SourceSelector.from(embed("Main 1 · Miami · 720p", server = "Miami", quality = "720p"))
        val hd =
            embed("Main 1 · Miami", server = "Miami", quality = "720p", url = "https://cdn/720")
        val fhd =
            embed("Main 1 · Miami", server = "Miami", quality = "1080p", url = "https://cdn/1080")

        assertTrue("a different quality is still the same provider/server", selector.matches(fhd))
        assertEquals(0, selector.rank(hd))
        assertEquals(1, selector.rank(fhd))

        val options =
            listOf(
                option("Main 2 · Nova", server = "Nova"),
                option("Main 1 · Miami", server = "Miami", quality = "1080p"),
                option("Main 1 · Miami", server = "Miami", quality = "720p")
            )
        assertEquals(2, bestMatchingOptionIndex(options, selector))
        assertNull(
            bestMatchingOptionIndex(
                options,
                SourceSelector.from(embed("Main 1 · Atlas", server = "Atlas"))
            )
        )
    }

    @Test
    fun source_selector_round_trips_through_serialization() {
        val selector = SourceSelector(providerKey = "main6", serverKey = "dcloud", quality = "720p")
        val json = Json.encodeToString(selector)
        assertEquals(selector, Json.decodeFromString<SourceSelector>(json))
    }

    @Test
    fun preferred_provider_orders_before_direct_first_and_host_rank() {
        val providers =
            listOf(
                EmbedProvider("MAIN_1", "Main 1", "https://direct.example/1"),
                EmbedProvider("MAIN_2", "Main 2", "https://slow.example/2"),
                EmbedProvider("MAIN_3", "Main 3", "https://slow.example/3"),
                EmbedProvider("MAIN_4", "Main 4", "https://direct.example/4"),
                EmbedProvider("MAIN_3_DUP", "Main 3 dup", "https://slow.example/3")
            )
        val direct = setOf("https://direct.example/1", "https://direct.example/4")
        val ranks =
            mapOf(
                "https://direct.example/1" to 10L,
                "https://direct.example/4" to 0L,
                "https://slow.example/2" to 5L,
                "https://slow.example/3" to 9L
            )
        val preferred = SourceSelector(providerKey = "main3", serverKey = "embed")

        val ordered =
            orderEmbedProviders(
                providers = providers,
                preferred = preferred,
                directSupported = { it in direct },
                hostRank = { ranks[it] ?: 0L }
            )

        assertEquals(
            listOf("Main 3", "Main 4", "Main 1", "Main 2"),
            ordered.map { it.label }
        )
        assertEquals(
            "duplicate url keeps the first provider",
            listOf("Main 4", "Main 1", "Main 2", "Main 3"),
            orderEmbedProviders(
                providers = providers,
                preferred = null,
                directSupported = { it in direct },
                hostRank = { ranks[it] ?: 0L }
            )
                .map { it.label }
        )
    }

    @Test
    fun order_mirrors_prefers_matching_provider_and_preserves_other_order() {
        val mirrors =
            listOf(
                MirrorSource("Main 1", "https://a"),
                MirrorSource("Main 5", "https://b", id = "MAIN_5"),
                MirrorSource("Main 2", "https://c")
            )
        val preferred = SourceSelector(providerKey = "main5", serverKey = "atlas")

        assertEquals(
            listOf("Main 5", "Main 1", "Main 2"),
            orderMirrors(mirrors, preferred).map { it.label }
        )
        assertEquals(mirrors, orderMirrors(mirrors, null))
    }

    @Test
    fun cached_hit_prefers_matching_healthy_source_without_breaking_health_or_rank() {
        val atlas = cached("Atlas", "Main 5 · Atlas", "Atlas", healthy = true)
        val nova = cached("Nova", "Main 5 · Nova", "Nova", healthy = true)
        val dcloud = cached("Dcloud", "Main 6 · Dcloud", "dcloud", healthy = true)
        val preferred =
            SourceSelector.from(embed("Main 5 · Atlas", server = "Atlas", providerId = "MAIN_5"))

        val ordered =
            orderCachedSources(listOf(nova, atlas, dcloud), preferred = preferred)

        assertEquals(listOf("Atlas", "Nova", "Dcloud"), ordered.map { it.label })
        assertEquals(
            "rank order is unchanged without a preferred source",
            listOf("Nova", "Atlas", "Dcloud"),
            orderCachedSources(listOf(nova, atlas, dcloud)).map { it.label }
        )

        val deadPreferred = cached("Atlas dead", "Main 5 · Atlas", "Atlas", healthy = false)
        val healthyChoice =
            chooseCachedHit(listOf(deadPreferred, nova, dcloud), preferred = preferred)
        assertEquals(listOf("Nova", "Dcloud", "Atlas dead"), healthyChoice.ordered.map { it.label })
        assertEquals("Nova", healthyChoice.winner?.label)

        val preferredChoice = chooseCachedHit(listOf(nova, atlas, dcloud), preferred)
        assertEquals("Atlas", preferredChoice.winner?.label)
        assertNotNull(preferredChoice.winner)
        assertNull(
            chooseCachedHit(
                listOf(
                    cached("A", "Main 5 · Atlas", "Atlas", healthy = false),
                    cached("B", "Main 6 · Dcloud", "dcloud", healthy = false)
                ),
                preferred
            )
                .winner
        )
    }

    @Test
    fun resolved_stream_carries_provider_id_from_embed() {
        val resolved = stream("Main 5 · Atlas", server = "Atlas", providerId = "MAIN_5")
        assertEquals("MAIN_5", resolved.providerId)
        val option = option("Main 5 · Atlas", server = "Atlas", providerId = "MAIN_5")
        assertEquals("main5", SourceSelector.from(option).providerKey)
    }
}
