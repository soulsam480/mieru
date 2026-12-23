package cx.miruro.app.data.embed

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import cx.miruro.app.data.canonicalSourceId
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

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
    val qualities: List<StreamQuality> = emptyList(),
    /** Stable outer provider id from embed_providers, carried across episodes. */
    val providerId: String = ""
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

    private val playlistFetcher = PlaylistBodyFetcher()
    private val vidlinkProxy = VidlinkApiProxy()

    suspend fun resolve(
        context: Context,
        embedUrl: String,
        provider: String,
        timeoutMs: Long? = null
    ): ResolvedEmbed? = resolveAll(context, embedUrl, provider, timeoutMs).firstOrNull()

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolveAll(
        context: Context,
        embedUrl: String,
        provider: String,
        timeoutMs: Long? = null
    ): List<ResolvedEmbed> {
        val profile = EmbedHostProfiles.forUrl(embedUrl)
        val pageTimeoutMs = EmbedHostProfiles.timeoutFor(profile, timeoutMs)
        val raw: List<ResolvedEmbed> =
            withContext(Dispatchers.Main) {
                val activity = context.findActivity()
                val host = embedUrl.substringAfter("//").substringBefore("/")
                Log.d(
                    TAG,
                    "resolve start host=$host profile=${profile.name} timeoutMs=$pageTimeoutMs"
                )

                if (activity == null) {
                    Log.w(TAG, "no activity: an unattached WebView never autoplays")
                    return@withContext emptyList()
                }

                // WebViews are heavy; a small pool keeps slow proof-of-work pages from starving
                // queued providers while still fitting the whole session's provider budget.
                webViews.withPermit {
                    Log.d(TAG, "resolve window host=$host profile=${profile.name}")
                    val frameLog = FrameDiagnosticLog()
                    suspendCancellableCoroutine { continuation ->
                        val root = activity.window?.decorView as? ViewGroup
                        val web =
                            WebView(activity).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.userAgentString = USER_AGENT
                            }
                        runCatching {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
                        }
                            .onFailure { Log.w(TAG, "third-party cookies failed: ${it.message}") }

                        val session =
                            EmbedSession(
                                web = web,
                                root = root,
                                provider = provider,
                                profile = profile,
                                onFinished = { result, reason ->
                                    Log.d(TAG, resolveLogLine(result, reason, host))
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

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    val main = request?.isForMainFrame == true
                                    val message =
                                        "load error main=$main code=${error?.errorCode} " +
                                            "desc=${error?.description} " +
                                            "url=${request?.url.toString().take(120)}"
                                    if (main) Log.w(TAG, message) else Log.d(TAG, message)
                                    if (main) session.onMainFrameError("load-error")
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    val main = request?.isForMainFrame == true
                                    val status = errorResponse?.statusCode
                                    val message =
                                        "http error main=$main status=$status " +
                                            "url=${request?.url.toString().take(120)}"
                                    if (main) Log.w(TAG, message) else Log.d(TAG, message)
                                    if (main) session.onMainFrameError("http-error-$status")
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    Log.w(
                                        TAG,
                                        "ssl error primary=${error?.primaryError} " +
                                            "url=${error?.url?.take(120)}"
                                    )
                                    // Never proceed through a bad certificate; cancel the request.
                                    handler?.cancel()
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest
                                ): WebResourceResponse? {
                                    val url = request.url.toString()
                                    if (isVidlinkApiUrl(url)) {
                                        if (!request.method.equals("GET", ignoreCase = true)) {
                                            Log.d(
                                                TAG,
                                                "vidlink api proxy skip method=${request.method} " +
                                                    "path=${request.url.path}"
                                            )
                                            return null
                                        }
                                        val cookie =
                                            runCatching {
                                                CookieManager.getInstance().getCookie(url)
                                            }
                                                .getOrNull()
                                        val attempt =
                                            vidlinkProxy.intercept(
                                                url = url,
                                                requestHeaders = request.requestHeaders,
                                                cookie = cookie,
                                                fallbackReferer = embedUrl,
                                                fallbackUserAgent = USER_AGENT
                                            )
                                        val body = attempt.body
                                        if (body != null) {
                                            Log.d(
                                                TAG,
                                                "vidlink api proxy ok " +
                                                    "path=${request.url.path} " +
                                                    "status=${attempt.statusCode} " +
                                                    "bytes=${body.body.size}"
                                            )
                                            return vidlinkWebResourceResponse(body)
                                        }
                                        Log.d(
                                            TAG,
                                            "vidlink api proxy fallthrough " +
                                                "path=${request.url.path} " +
                                                "status=${attempt.statusCode} " +
                                                "reason=${attempt.reason}"
                                        )
                                        return null
                                    }
                                    if (isPlaylistUrl(url)) {
                                        val headers = headersFor(request, url)
                                        val host =
                                            url.substringAfter("//").substringBefore("/")
                                        Log.d(
                                            TAG,
                                            "playlist request kind=${playlistKind(url)} " +
                                                "host=$host headers=${headers.keys}"
                                        )
                                        session.onPlaylistRequest(url, headers)
                                    } else if (
                                        profile.diagnoseFrames && !request.isForMainFrame
                                    ) {
                                        val shape = frameLog.record(url)
                                        if (shape != null) {
                                            Log.d(
                                                TAG,
                                                "subframe request method=${request.method} " +
                                                    "url=$shape"
                                            )
                                        }
                                    }
                                    return null
                                }
                            }

                        // Two pixels on screen is the difference between a player that autoplays
                        // and one that sits waiting for a gesture it will never get.
                        runCatching { root?.addView(web, ViewGroup.LayoutParams(2, 2)) }
                            .onFailure { Log.w(TAG, "attach failed: ${it.message}") }

                        continuation.invokeOnCancellation { session.cancel() }
                        session.start(embedUrl, pageTimeoutMs)
                    }
                }
            }
        if (raw.size <= 1) return raw
        return keepTopLevelPlaylists(raw) { playlist -> playlistFetcher.fetch(playlist) }
    }

    private companion object {
        const val TAG = "EmbedResolver"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/156.0.0.0 Mobile Safari/537.36"

        val webViews = Semaphore(EmbedHostProfiles.WEB_VIEW_PERMITS)

        fun resolveLogLine(result: List<ResolvedEmbed>, reason: String, host: String): String =
            when {
                result.isNotEmpty() ->
                    "resolve ok sources=${result.size} reason=$reason host=" +
                        result.first().url.substringAfter("//").substringBefore("/")

                reason == "timeout" -> "resolve timeout host=$host"

                else -> "resolve empty reason=$reason host=$host"
            }

        fun playlistKind(url: String): String {
            val lower = url.lowercase()
            return when {
                isDashLike(url) -> "dash"

                lower.contains(".m3u8") ||
                    (lower.contains("master") && lower.contains("hls")) -> "hls"

                lower.contains(".mp4") -> "mp4"

                else -> "other"
            }
        }

        /** Only headers a CDN checks survive; the cookie jar is read separately. */
        fun headersFor(request: WebResourceRequest, url: String): Map<String, String> {
            val cookie =
                runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            return extractPlaylistHeaders(request.requestHeaders, cookie)
        }

        fun vidlinkWebResourceResponse(body: VidlinkProxyBody): WebResourceResponse {
            val (mimeType, encoding) = proxyContentType(body.contentType)
            return WebResourceResponse(
                mimeType,
                encoding,
                body.statusCode,
                if (body.statusCode in 200..299) "OK" else "",
                body.headers,
                ByteArrayInputStream(body.body)
            )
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
    private val profile: EmbedHostProfile,
    private val onFinished: (List<ResolvedEmbed>, String) -> Unit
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
        val hardTimeout = Runnable { finishNow("timeout") }
        timeout = hardTimeout
        main.postDelayed(hardTimeout, timeoutMs)
        web.loadUrl(embedUrl)
    }

    fun onPageFinished(url: String?) {
        if (finished.get()) return
        Log.d(TAG, "page finished ${url?.take(80)}")
        nudgePlayback()
        probeSelects { result -> onProbed(result) }
    }

    fun onMainFrameError(reason: String) {
        if (finished.get()) return
        Log.w(TAG, "page load failed reason=$reason host=${web.url?.take(80)}")
        finishNow(reason)
    }

    fun onPlaylistRequest(url: String, headers: Map<String, String>) {
        if (finished.get()) return
        main.post { if (!finished.get()) onPlaylist(url, headers) }
    }

    fun cancel() {
        finishNow("cancelled")
    }

    private fun nudgePlayback() {
        runCatching { web.evaluateJavascript(EmbedDomPolicy.PLAYBACK_NUDGE_JS, null) }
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
        if (now - pageProbeStartedAt >= profile.selectDetectWaitMs) return
        val runnable =
            Runnable {
                pageProbe = null
                if (finished.get() || enumerating || collected.isNotEmpty()) return@Runnable
                if (SystemClock.uptimeMillis() - pageProbeStartedAt >= profile.selectDetectWaitMs) {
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
                        result == null -> finishNow("settled")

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
                if (SystemClock.uptimeMillis() - selectWaitStartedAt >=
                    profile.selectOptionsWaitMs
                ) {
                    finishNow("select-options-timeout")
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
        options.addAll(serverSelect.options.take(profile.maxServerOptions))
        optionIndex = -1
        advanceOption()
    }

    private fun advanceOption() {
        if (finished.get()) return
        clearOptionTimers()
        attribution.reset()
        optionIndex += 1
        if (optionIndex >= options.size) {
            finishNow("enumerated")
            return
        }
        val currentSelect = select ?: return
        val option = options[optionIndex]
        activeLabel = EmbedDomPolicy.optionLabel(currentSelect, option)
        optionGotPlaylist = false
        logOptionSelection(option)
        runCatching {
            web.evaluateJavascript(
                EmbedDomPolicy.selectOptionJs(currentSelect.index, option.index),
                null
            )
        }
        main.postDelayed(
            {
                if (!finished.get()) {
                    nudgePlayback()
                    logFrameTarget()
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
        main.postDelayed(timeoutRunnable, profile.optionWaitMs)
    }

    private fun logOptionSelection(option: ServerOption) {
        if (!profile.diagnoseFrames) return
        Log.d(
            TAG,
            optionDiagnosticLine(optionIndex, activeLabel, absoluteOptionTarget(option.value))
        )
    }

    private fun absoluteOptionTarget(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("http://") || value.startsWith("https://")) return value
        val base = runCatching { web.url }.getOrNull().orEmpty()
        return resolveUrl(base, value)
    }

    private fun logFrameTarget() {
        if (!profile.diagnoseFrames || finished.get()) return
        runCatching {
            web.evaluateJavascript(EmbedDomPolicy.FRAME_SRC_JS) { raw ->
                if (finished.get()) return@evaluateJavascript
                val src = EmbedDomPolicy.parseFrameSrc(raw) ?: return@evaluateJavascript
                val shape = urlShape(src) ?: return@evaluateJavascript
                Log.d(TAG, "premium iframe target=$shape")
            }
        }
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

    private fun finishNow(reason: String) {
        if (!finished.compareAndSet(false, true)) return
        main.post {
            timeout?.let(main::removeCallbacks)
            stopSettle()
            stopSelectPoll()
            stopPageProbe()
            clearOptionTimers()
            val result = buildResult()
            runCatching { root?.removeView(web) }
            runCatching { web.stopLoading() }
            runCatching { web.destroy() }
            onFinished(result, reason)
        }
    }

    private fun buildResult(): List<ResolvedEmbed> {
        val values = collected.values.toList()
        if (values.size <= 1) return values
        return values.mapIndexed { index, embed ->
            if (embed.server.isBlank() && index > 0) {
                embed.copy(provider = "${embed.provider} · Stream ${index + 1}")
            } else {
                embed
            }
        }
    }

    private companion object {
        const val TAG = "EmbedResolver"
        const val SETTLE_AFTER_FIRST_MS = 400L
        const val SELECT_POLL_MS = 250L
        const val PAGE_PROBE_MS = 350L
        const val SELECT_NUDGE_MS = 120L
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
