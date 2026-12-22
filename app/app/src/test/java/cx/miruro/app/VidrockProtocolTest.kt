package cx.miruro.app

import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.StreamHealthCheck
import cx.miruro.app.data.embed.VidrockCrypto
import cx.miruro.app.data.embed.VidrockKeyParser
import cx.miruro.app.data.embed.VidrockResolver
import cx.miruro.app.data.embed.VidrockStream
import cx.miruro.app.data.embed.directEmbed
import cx.miruro.app.data.embed.streamMirrorSources
import java.security.GeneralSecurityException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The direct protocol, off the network: AES-GCM, key extraction and the movie/tv routes. */
class VidrockProtocolTest {

    private val key = ByteArray(32) { it.toByte() }
    private val bundleKey = VidrockKeyParser.decodeKeyMaterial(HEX_KEY)!!

    @Test
    fun decrypts_a_known_aes_gcm_token() {
        val plain = VidrockCrypto.decrypt(TOKEN, key)

        assertEquals("https://cdn.example.com/master.m3u8", plain)
    }

    @Test
    fun a_wrong_key_fails_the_tag_check() {
        val wrong = ByteArray(32) { (it + 1).toByte() }

        assertThrows(GeneralSecurityException::class.java) { VidrockCrypto.decrypt(TOKEN, wrong) }
    }

    @Test
    fun finds_the_hex_key_before_the_import_key_call() {
        val found = VidrockKeyParser.findKey(BUNDLE_SNIPPET)

        assertNotNull("structural search missed the key", found)
        assertEquals(bundleKey.toList(), found!!.toList())
    }

    @Test
    fun finds_a_base64url_key_before_the_import_key_call() {
        val expected = ByteArray(32) { it.toByte() }

        val found = VidrockKeyParser.findKey(BASE64_BUNDLE_SNIPPET)

        assertNotNull("structural search missed the base64url key", found)
        assertEquals(expected.toList(), found!!.toList())
    }

    @Test
    fun key_candidates_cover_minifier_drift() {
        val found = VidrockKeyParser.candidates(BUNDLE_SNIPPET)

        assertTrue(
            "the key literal was not offered as a candidate",
            found.any {
                it.contentEquals(bundleKey)
            }
        )
    }

    @Test
    fun routes_tv_and_movie_embeds_to_the_matching_api_path() {
        assertEquals(
            "/api/tv/303745/1/1",
            VidrockResolver.apiPath("https://vidrock.to/tv/303745/1/1")
        )
        assertEquals(
            "/api/movie/155",
            VidrockResolver.apiPath("https://vidrock.net/movie/155")
        )
        assertEquals(
            "/api/movie/155",
            VidrockResolver.apiPath("https://vidrock.to/movie/155/1/1")
        )
        assertNull(VidrockResolver.apiPath("https://vidrock.to/embed/abc"))
        assertTrue(VidrockResolver.supports("https://vidrock.to/tv/1/1/1"))
        assertFalse(VidrockResolver.supports("https://viduki.net/tv/1/1/1"))
    }

    private companion object {
        /** key = 000102...1f, iv = 001122...aabb, plaintext = the url asserted above. */
        const val TOKEN =
            "ABEiM0RVZneImaq7svKEwzxdZDELBK4yH_TjUElu1ntxBRaY5-5lhPTCMNZL9dAjLbQ7wWPL8VMAB86ZHT6G"

        const val HEX_KEY =
            "7f3e9c2a8b5d1f4e6a9c3b7d2e5f8a1c4b6d9e2f5a8c1b4d7e9f2a5c8b1d4e7f"

        /** Trimmed from the deploy that introduced the protocol: hex key, hex decoder, importKey. */
        const val BUNDLE_SNIPPET =
            "const ow=new Error(\"Invalid base64url length\");" +
                "bZ=\"7f3e9c2a8b5d1f4e6a9c3b7d2e5f8a1c4b6d9e2f5a8c1b4d7e9f2a5c8b1d4e7f\";" +
                "function EZ(r){const e=new Uint8Array(r.length/2);" +
                "for(let t=0;t<e.length;t++)e[t]=parseInt(r.substr(t*2,2),16);return e}" +
                "function wZ(r){let e=r.replace(/-/g,\"+\").replace(/_/g,\"/\");" +
                "const t=e.length%4;if(t===2)e+=\"==\";else if(t===3)e+=\"=\";" +
                "else if(t===1)throw new Error(\"Invalid base64url length\");" +
                "const n=atob(e),s=new Uint8Array(n.length);" +
                "for(let i=0;i<n.length;i++)s[i]=n.charCodeAt(i);return s}" +
                "let Ju=null;async function SZ(){if(Ju)return Ju;const r=EZ(bZ);" +
                "return Ju=await crypto.subtle.importKey(\"raw\"," +
                "r.buffer.slice(r.byteOffset,r.byteOffset+r.byteLength),{name:\"AES-GCM\"},!1,[\"decrypt\"]),Ju}"

        /** The same shape with a base64url constant, which a later deploy may use again. */
        const val BASE64_BUNDLE_SNIPPET =
            "function zZ(v){return v}" +
                "const kQ=\"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8\";" +
                "async function ZZ(){const r=zZ(kQ);" +
                "return await crypto.subtle.importKey(\"raw\",r,{name:\"AES-GCM\"},!1,[\"decrypt\"])}"
    }
}

/**
 * The direct path against the live site. Vidrock rotates the bundle hash and the key with each
 * deploy; a key extraction that silently stops working turns this red instead of passing empty.
 */
class VidrockLiveTest {

    @Test(timeout = 60_000)
    fun the_dead_host_that_used_to_reach_the_player_is_rejected() = runBlocking {
        assertFalse(
            "the dead host answered as healthy",
            StreamHealthCheck().isHealthy("https://planetaryodyssey.xyz/test.m3u8")
        )
    }

    @Test(timeout = 120_000)
    fun resolves_real_tv_and_movie_pages_to_healthy_playlists() = runBlocking {
        val health = StreamHealthCheck()

        val tv = healthyStreams("https://vidrock.to/tv/303745/1/1", health)
        assertTrue("tv: no healthy direct streams (key, API, or Referer changed)", tv.isNotEmpty())
        assertTrue("tv: a stream was not an http url", tv.all { it.url.startsWith("http") })
        assertTrue(
            "tv: a direct stream has no Referer",
            tv.all { !it.headers["Referer"].isNullOrBlank() }
        )

        val movie = healthyStreams("https://vidrock.to/movie/155", health)
        assertTrue(
            "movie: no healthy direct streams (route, key, or Referer changed)",
            movie.isNotEmpty()
        )
        assertTrue(
            "movie: a direct stream has no Referer",
            movie.all { !it.headers["Referer"].isNullOrBlank() }
        )
    }

    /** The app path: map decrypted streams with their Referer, then run the production retry. */
    private suspend fun healthyStreams(
        embedUrl: String,
        health: StreamHealthCheck
    ): List<ResolvedEmbed> = streamMirrorSources(
        direct = true,
        fetchDirect = {
            resolveWithRetry(embedUrl).map { directEmbed(it, "VidRock") }
        },
        fetchWeb = { emptyList() },
        inspect = { candidates, emit ->
            health.healthy(candidates).also { healthy -> healthy.forEach { emit(it) } }
        }
    )

    /**
     * One retry for a slow-but-working site. A genuine key or API break fails both attempts, so the
     * assertions still go red; a site that answers after the resolver's 30 s call timeout passes.
     */
    private suspend fun resolveWithRetry(embedUrl: String): List<VidrockStream> {
        val first = VidrockResolver.resolve(embedUrl)
        if (first.isNotEmpty()) return first
        return VidrockResolver.resolve(embedUrl)
    }
}
