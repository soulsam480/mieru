package cx.miruro.app.data.embed

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import cx.miruro.app.data.Http
import cx.miruro.app.data.canonicalSourceId
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A playlist the embed page asked for, plus the headers it sent to get it. */
@Serializable
data class ResolvedEmbed(
    val url: String,
    val headers: Map<String, String>,
    /** Readable label: provider, or provider plus inner server / quality. */
    val provider: String,
    /** Inner server name from a multi-server provider; blank when the page had one playlist. */
    val server: String = "",
    val language: String = "",
    val flag: String = "",
    /** Set when this source came from one entry of a JSON quality list. */
    val quality: String = "",
    /** Resolutions known for this source; HLS master variants or selectable quality URLs. */
    val qualities: List<StreamQuality> = emptyList()
) {
    /** Stable identity: two sources with the same label but different URLs are still distinct. */
    val sourceId: String get() = canonicalSourceId(provider, server, url)
}

/**
 * Turns an embed page into playable playlists by loading it in a WebView that is attached to the
 * window but two pixels square, so the page behaves like a visible player without showing
 * anything. It watches the traffic for playlist requests, enumerates server-list `<select>`
 * options when the page has one, and tears itself down once bounded collection finishes.
 */
class EmbedResolver {

    suspend fun resolve(
        context: Context,
        embedUrl: String,
        provider: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): ResolvedEmbed? = resolveAll(context, embedUrl, provider, timeoutMs).firstOrNull()

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolveAll(
        context: Context,
        embedUrl: String,
        provider: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): List<ResolvedEmbed> {
        val raw: List<ResolvedEmbed> =
            withContext(Dispatchers.Main) {
                val activity = context.findActivity()
                Log.d(
                    TAG,
                    "resolve start host=${embedUrl.substringAfter("//").substringBefore("/")}"
                )

                if (activity == null) {
                    Log.w(TAG, "no activity: an unattached WebView never autoplays")
                    return@withContext emptyList()
                }

                // WebViews are heavy; many providers resolve in the background at once, so only
                // a couple may load pages concurrently.
                webViews.withPermit {
                    suspendCancellableCoroutine { continuation ->
                        val root = activity.window?.decorView as? ViewGroup
                        val web =
                            WebView(activity).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.userAgentString = USER_AGENT
                            }

                        val session =
                            EmbedSession(
                                web = web,
                                root = root,
                                provider = provider,
                                onFinished = { result ->
                                    Log.d(
                                        TAG,
                                        if (result.isEmpty()) {
                                            "resolve timeout"
                                        } else {
                                            "resolve ok sources=${result.size} host=" +
                                                result.first().url
                                                    .substringAfter("//")
                                                    .substringBefore("/")
                                        }
                                    )
                                    if (continuation.isActive) {
                                        continuation.resumeWith(Result.success(result))
                                    }
                                }
                            )

                        web.webViewClient =
                            object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    session.onPageFinished(url)
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest
                                ): WebResourceResponse? {
                                    val url = request.url.toString()
                                    if (isPlaylist(url)) {
                                        session.onPlaylistRequest(url, headersFor(request, url))
                                    }
                                    return null
                                }
                            }

                        // Two pixels on screen is the difference between a player that autoplays
                        // and one that sits waiting for a gesture it will never get.
                        runCatching { root?.addView(web, ViewGroup.LayoutParams(2, 2)) }
                            .onFailure { Log.w(TAG, "attach failed: ${it.message}") }

                        continuation.invokeOnCancellation { session.cancel() }
                        session.start(embedUrl, timeoutMs)
                    }
                }
            }
        if (raw.size <= 1) return raw
        return keepTopLevelPlaylists(raw) { playlist -> fetchPlaylistBody(playlist) }
    }

    /** Reads a captured playlist body so variants of a master are not kept as separate sources. */
    private suspend fun fetchPlaylistBody(playlist: ResolvedEmbed): String? =
        suspendCancellableCoroutine { continuation ->
            val request =
                try {
                    Request.Builder()
                        .url(playlist.url)
                        .get()
                        .header("Accept", "*/*")
                        .apply {
                            if (playlist.headers.keys.none { it.equals("User-Agent", true) }) {
                                header("User-Agent", Http.UA)
                            }
                            playlist.headers.forEach { (name, value) -> header(name, value) }
                        }
                        .build()
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
            val call = playlistClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val body =
                            runCatching {
                                response.use { result ->
                                    if (!result.isSuccessful) {
                                        null
                                    } else {
                                        result.body.byteStream().use { stream ->
                                            val bytes = ByteArray(MAX_PLAYLIST_BODY_BYTES)
                                            var total = 0
                                            while (total < bytes.size) {
                                                val read =
                                                    stream.read(bytes, total, bytes.size - total)
                                                if (read <= 0) break
                                                total += read
                                            }
                                            bytes.copyOf(total).decodeToString()
                                        }
                                    }
                                }
                            }
                                .getOrNull()
                        if (continuation.isActive) continuation.resume(body)
                    }
                }
            )
        }

    private companion object {
        const val TAG = "EmbedResolver"
        const val DEFAULT_TIMEOUT_MS = 15_000L
        const val MAX_PLAYLIST_BODY_BYTES = 64 * 1024
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/156.0.0.0 Mobile Safari/537.36"

        val webViews = Semaphore(2)
        val playlistClient =
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()

        fun isPlaylist(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains(".m3u8") ||
                lower.contains(".mp4") ||
                (lower.contains("master") && lower.contains("hls"))
        }

        /** Only headers a CDN checks survive; the cookie jar is read separately. */
        fun headersFor(request: WebResourceRequest, url: String): Map<String, String> = buildMap {
            request.requestHeaders.forEach { (name, value) ->
                when (name.lowercase()) {
                    "referer", "origin", "user-agent" -> put(name, value)
                }
            }
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let {
                put("Cookie", it)
            }
        }
    }
}

/**
 * Drives one hidden WebView: sniffs the first playlist quickly, collects multiple distinct
 * playlists for a short settle window, or enumerates a server-list `<select>` option by option.
 * Everything that touches the WebView runs on the main thread.
 */
private class EmbedSession(
    private val web: WebView,
    private val root: ViewGroup?,
    private val provider: String,
    private val onFinished: (List<ResolvedEmbed>) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val finished = AtomicBoolean(false)
    private val collected = LinkedHashMap<String, ResolvedEmbed>()
    private val options = ArrayList<ServerOption>()
    private val probeCallbacks = ArrayList<(ServerSelect?) -> Unit>()

    private var probing = false
    private var select: ServerSelect? = null
    private var enumerating = false
    private var optionIndex = -1
    private var activeLabel: String? = null
    private var optionGotPlaylist = false
    private var selectWaitStartedAt = 0L
    private var pageProbeStartedAt = 0L
    private val attribution = OptionAttributionPolicy()

    private var timeout: Runnable? = null
    private var settle: Runnable? = null
    private var selectPoll: Runnable? = null
    private var pageProbe: Runnable? = null
    private var optionTimeout: Runnable? = null
    private var optionAdvance: Runnable? = null

    fun start(embedUrl: String, timeoutMs: Long) {
        val hardTimeout = Runnable { finishNow() }
        timeout = hardTimeout
        main.postDelayed(hardTimeout, timeoutMs)
        web.loadUrl(embedUrl)
    }

    fun onPageFinished(url: String?) {
        if (finished.get()) return
        Log.d(TAG, "page finished ${url?.take(80)}")
        web.evaluateJavascript(START_PLAYBACK_JS, null)
        probeSelects { result -> onProbed(result) }
    }

    fun onPlaylistRequest(url: String, headers: Map<String, String>) {
        if (finished.get()) return
        main.post { if (!finished.get()) onPlaylist(url, headers) }
    }

    fun cancel() {
        finishNow()
    }

    private fun onPlaylist(url: String, headers: Map<String, String>) {
        if (finished.get()) return
        stopPageProbe()
        if (enumerating) {
            val now = SystemClock.uptimeMillis()
            if (!optionGotPlaylist) {
                optionGotPlaylist = true
                recordPlaylist(url, headers, activeLabel)
                optionTimeout?.let(main::removeCallbacks)
                optionTimeout = null
            }
            // Repeated requests from this option (for example variant playlists) keep the current
            // label active longer, but the wait is bounded so one busy option cannot stall all.
            scheduleAdvanceFromOption(attribution.onPlaylist(now))
            return
        }
        recordPlaylist(url, headers, null)
        probeSelects { result -> onProbed(result) }
    }

    private fun recordPlaylist(url: String, headers: Map<String, String>, label: String?) {
        val server = label?.trim().orEmpty()
        val existing = collected[url]
        if (existing == null) {
            collected[url] =
                ResolvedEmbed(
                    url = url,
                    headers = headers,
                    provider = if (server.isBlank()) provider else "$provider · $server",
                    server = server
                )
        } else if (existing.server.isBlank() && server.isNotBlank()) {
            collected[url] =
                existing.copy(provider = "$provider · $server", server = server)
        }
    }

    private fun probeSelects(onResult: (ServerSelect?) -> Unit) {
        if (finished.get()) return
        probeCallbacks += onResult
        if (probing) return
        probing = true
        runCatching {
            web.evaluateJavascript(EmbedDomPolicy.PROBE_SERVER_SELECTS_JS) { raw ->
                probing = false
                if (finished.get()) return@evaluateJavascript
                val chosen =
                    EmbedDomPolicy.chooseServerSelect(
                        EmbedDomPolicy.parseServerSelects(raw)
                    )
                drainProbeCallbacks(chosen)
            }
        }.onFailure {
            probing = false
            drainProbeCallbacks(null)
        }
    }

    private fun drainProbeCallbacks(result: ServerSelect?) {
        val callbacks = probeCallbacks.toList()
        probeCallbacks.clear()
        callbacks.forEach { it(result) }
    }

    private fun onProbed(result: ServerSelect?) {
        if (finished.get() || enumerating) return
        if (result != null) {
            stopPageProbe()
            select = result
            if (result.options.isNotEmpty()) {
                stopSelectPoll()
                startEnumeration(result)
            } else {
                ensureSelectPoll()
            }
            return
        }
        if (collected.isNotEmpty()) {
            stopPageProbe()
            scheduleSettle()
        } else {
            schedulePageProbe()
        }
    }

    private fun schedulePageProbe() {
        if (finished.get() || enumerating || pageProbe != null) return
        val now = SystemClock.uptimeMillis()
        if (pageProbeStartedAt == 0L) pageProbeStartedAt = now
        if (now - pageProbeStartedAt >= PAGE_SELECT_WAIT_MS) return
        val runnable =
            Runnable {
                pageProbe = null
                if (finished.get() || enumerating || collected.isNotEmpty()) return@Runnable
                if (SystemClock.uptimeMillis() - pageProbeStartedAt >= PAGE_SELECT_WAIT_MS) {
                    return@Runnable
                }
                probeSelects { result ->
                    if (finished.get() || enumerating) return@probeSelects
                    if (result != null) onProbed(result) else schedulePageProbe()
                }
            }
        pageProbe = runnable
        main.postDelayed(runnable, PAGE_PROBE_MS)
    }

    private fun stopPageProbe() {
        pageProbe?.let(main::removeCallbacks)
        pageProbe = null
    }

    private fun scheduleSettle(delayMs: Long = SETTLE_AFTER_FIRST_MS) {
        if (finished.get() || enumerating) return
        settle?.let(main::removeCallbacks)
        val runnable =
            Runnable {
                settle = null
                if (finished.get() || enumerating) return@Runnable
                probeSelects { result ->
                    if (finished.get() || enumerating) return@probeSelects
                    when {
                        result == null -> finishNow()

                        result.options.isNotEmpty() -> startEnumeration(result)

                        else -> {
                            select = result
                            ensureSelectPoll()
                        }
                    }
                }
            }
        settle = runnable
        main.postDelayed(runnable, delayMs)
    }

    private fun stopSettle() {
        settle?.let(main::removeCallbacks)
        settle = null
    }

    private fun ensureSelectPoll() {
        if (finished.get() || selectPoll != null || enumerating) return
        selectWaitStartedAt = SystemClock.uptimeMillis()
        scheduleSelectPoll(SELECT_POLL_MS)
    }

    private fun scheduleSelectPoll(delayMs: Long) {
        val runnable =
            Runnable {
                selectPoll = null
                if (finished.get() || enumerating) return@Runnable
                if (SystemClock.uptimeMillis() - selectWaitStartedAt >= SELECT_OPTIONS_WAIT_MS) {
                    finishNow()
                    return@Runnable
                }
                probeSelects { result ->
                    if (finished.get() || enumerating) return@probeSelects
                    if (result != null && result.options.isNotEmpty()) {
                        startEnumeration(result)
                    } else {
                        scheduleSelectPoll(SELECT_POLL_MS)
                    }
                }
            }
        selectPoll = runnable
        main.postDelayed(runnable, delayMs)
    }

    private fun stopSelectPoll() {
        selectPoll?.let(main::removeCallbacks)
        selectPoll = null
    }

    private fun startEnumeration(serverSelect: ServerSelect) {
        if (finished.get() || enumerating) return
        stopSelectPoll()
        stopPageProbe()
        stopSettle()
        enumerating = true
        select = serverSelect
        options.clear()
        options.addAll(serverSelect.options.take(MAX_SERVER_OPTIONS))
        optionIndex = -1
        advanceOption()
    }

    private fun advanceOption() {
        if (finished.get()) return
        clearOptionTimers()
        attribution.reset()
        optionIndex += 1
        if (optionIndex >= options.size) {
            finishNow()
            return
        }
        val currentSelect = select ?: return
        val option = options[optionIndex]
        activeLabel = EmbedDomPolicy.optionLabel(currentSelect, option)
        optionGotPlaylist = false
        runCatching {
            web.evaluateJavascript(
                EmbedDomPolicy.selectOptionJs(currentSelect.index, option.index),
                null
            )
        }
        main.postDelayed(
            {
                if (!finished.get()) {
                    runCatching { web.evaluateJavascript(START_PLAYBACK_JS, null) }
                }
            },
            SELECT_NUDGE_MS
        )
        val timeoutRunnable =
            Runnable {
                optionTimeout = null
                if (!finished.get()) advanceOption()
            }
        optionTimeout = timeoutRunnable
        main.postDelayed(timeoutRunnable, OPTION_WAIT_MS)
    }

    private fun scheduleAdvanceFromOption(delayMs: Long) {
        optionTimeout?.let(main::removeCallbacks)
        optionTimeout = null
        optionAdvance?.let(main::removeCallbacks)
        val runnable =
            Runnable {
                optionAdvance = null
                if (finished.get()) return@Runnable
                val now = SystemClock.uptimeMillis()
                if (!attribution.shouldAdvance(now)) {
                    scheduleAdvanceFromOption(attribution.nextDelay(now))
                    return@Runnable
                }
                advanceOption()
            }
        optionAdvance = runnable
        main.postDelayed(runnable, delayMs)
    }

    private fun clearOptionTimers() {
        optionTimeout?.let(main::removeCallbacks)
        optionTimeout = null
        optionAdvance?.let(main::removeCallbacks)
        optionAdvance = null
    }

    private fun finishNow() {
        if (!finished.compareAndSet(false, true)) return
        main.post {
            timeout?.let(main::removeCallbacks)
            stopSettle()
            stopSelectPoll()
            stopPageProbe()
            clearOptionTimers()
            val result = buildResult()
            runCatching {
                root?.removeView(web)
                web.stopLoading()
                web.destroy()
            }
            onFinished(result)
        }
    }

    private fun buildResult(): List<ResolvedEmbed> {
        val values = collected.values.toList()
        if (values.size <= 1) return values
        return values.mapIndexed { index, embed ->
            if (embed.server.isBlank() && index > 0) {
                val server = "Stream ${index + 1}"
                embed.copy(provider = "${embed.provider} · $server", server = server)
            } else {
                embed
            }
        }
    }

    private companion object {
        const val TAG = "EmbedResolver"
        const val SETTLE_AFTER_FIRST_MS = 400L
        const val SELECT_POLL_MS = 250L
        const val SELECT_OPTIONS_WAIT_MS = 3_000L
        const val PAGE_PROBE_MS = 350L
        const val PAGE_SELECT_WAIT_MS = 3_000L
        const val SELECT_NUDGE_MS = 120L
        const val OPTION_WAIT_MS = 1_200L
        const val MAX_SERVER_OPTIONS = 12
        const val START_PLAYBACK_JS =
            "(function(){" +
                "var v=document.querySelector('video');" +
                "if(v){v.muted=true;v.volume=0;if(v.play){v.play().catch(function(){})}}" +
                "var b=document.querySelector('[class*=play],[aria-label*=lay],button');" +
                "if(b){b.click()}" +
                "})()"
    }
}

private fun Context.findActivity(): Activity? {
    var candidate = this
    while (candidate is ContextWrapper) {
        if (candidate is Activity) return candidate
        candidate = candidate.baseContext
    }
    return null
}
