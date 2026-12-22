package cx.miruro.app

import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.VidrockCrypto
import cx.miruro.app.data.embed.decryptVidrockStreams
import cx.miruro.app.data.embed.directEmbed
import cx.miruro.app.data.embed.initialEmbedOptions
import cx.miruro.app.data.embed.parseVidrockProviders
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vidrock's API shape keeps every server, its language and its flag. */
class VidrockServersTest {

    private val key = ByteArray(32) { (it * 7 + 3).toByte() }
    private val servers =
        listOf(
            "Atlas",
            "Nova",
            "Astra",
            "Orion",
            "Luna",
            "Lyra",
            "Elara",
            "Vega",
            "Aether",
            "Solara",
            "Altair",
            "Cyra",
            "Seren",
            "Aeris",
            "Vela"
        )

    private fun encrypt(plain: String): String {
        val iv = ByteArray(12) { (it * 3 + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv)
        )
        val sealed = cipher.doFinal(plain.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + sealed)
    }

    private fun payload(): String = buildJsonObject {
        servers.forEach { server ->
            put(
                server,
                buildJsonObject {
                    put("url", JsonPrimitive(encrypt("https://cdn.example/$server/master.m3u8")))
                    put("language", JsonPrimitive(if (server == "Nova") "English" else "Multi"))
                    put("flag", JsonPrimitive("flag-$server"))
                    put("type", JsonPrimitive("hls"))
                }
            )
        }
    }.toString()

    @Test
    fun every_populated_server_and_its_flag_is_retained() {
        val parsed = parseVidrockProviders(payload())
        assertNotNull(parsed)
        assertEquals(15, parsed!!.size)
        assertEquals("flag-Nova", parsed["Nova"]!!.flag)
        assertEquals("English", parsed["Nova"]!!.language)

        val streams = decryptVidrockStreams(parsed, key, "https://vidrock.to/")
        assertEquals(15, streams.size)
        assertEquals(servers.toSet(), streams.map { it.server }.toSet())
        val nova = streams.first { it.server == "Nova" }
        assertEquals("https://cdn.example/Nova/master.m3u8", nova.url)
        assertEquals("flag-Nova", nova.flag)
        assertEquals("English", nova.language)

        val embeds = streams.map { directEmbed(it, "Main 5") }
        assertEquals(15, embeds.size)
        assertEquals("15 unique labels", 15, embeds.map { it.provider }.distinct().size)
        val novaEmbed = embeds.first { it.server == "Nova" }
        assertEquals("Main 5 · Nova", novaEmbed.provider)
        assertEquals("flag-Nova", novaEmbed.flag)
        assertEquals("English", novaEmbed.language)
        assertEquals("https://vidrock.to/", novaEmbed.headers["Referer"])
    }

    @Test
    fun all_fifteen_servers_survive_cache_roundtrip_and_handoff() {
        val streams =
            decryptVidrockStreams(
                parseVidrockProviders(payload())!!,
                key,
                "https://vidrock.to/"
            )
        val sources =
            streams.map { stream ->
                val embed = directEmbed(stream, "Main 5")
                SourceStream(
                    label = embed.provider,
                    stream = embed,
                    origin = "https://vidrock.to/tv/73375/2/1"
                )
            }
        val file =
            File(Files.createTempDirectory("vidrock").toFile(), "resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        val cacheKey = ResolvedPlaybackCache.Key("73375", "TV", 2, 1)
        ResolvedPlaybackCache.put(
            cacheKey,
            ResolvedPlaybackCache.Hit(
                sources = sources,
                caption = "S2 E1",
                untried = emptyList()
            )
        )

        ResolvedPlaybackCache.attach(file)
        val hit = ResolvedPlaybackCache.get(cacheKey)!!
        assertEquals(15, hit.sources.size)
        val request =
            PlaybackRequest(
                stream = hit.sources.first().stream,
                title = "Show",
                caption = "S2 E1",
                mediaId = "73375",
                kind = "TV",
                poster = null,
                season = 2,
                episode = 1,
                sources = hit.sources
            )
        val options = initialEmbedOptions(request)

        assertEquals(15, options.size)
        assertEquals(15, options.map { it.sourceId }.distinct().size)
        assertEquals(15, options.map { it.label }.distinct().size)
        assertEquals(15, options.map { it.stream.flag }.distinct().size)
    }

    @Test
    fun blank_urls_are_skipped_but_valid_servers_survive() {
        val body =
            """{"Nova":{"url":"${encrypt(
                "https://cdn.example/Nova.m3u8"
            )}","language":"English","flag":"f","type":"hls"},"Atlas":{"url":"","language":"English","flag":"g","type":"hls"}}"""

        val parsed = parseVidrockProviders(body)!!
        val streams = decryptVidrockStreams(parsed, key, "https://vidrock.to/")

        assertEquals(listOf("Nova"), streams.map { it.server })
        assertEquals("https://cdn.example/Nova.m3u8", streams.single().url)
    }

    @Test
    fun malformed_payload_returns_null_instead_of_throwing() {
        assertEquals(null, parseVidrockProviders("not json"))
        assertEquals(null, parseVidrockProviders("[]"))
        assertTrue(
            VidrockCrypto.decrypt(encrypt("https://cdn.example/a.m3u8"), key).startsWith("http")
        )
    }
}
