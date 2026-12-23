package cx.miruro.app.data.embed

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One option of an embed page's server `<select>`. */
data class ServerOption(val index: Int, val label: String, val value: String)

/** A server-list `<select>` found in an embed page. */
data class ServerSelect(
    val index: Int,
    val id: String,
    val name: String,
    val className: String = "",
    val options: List<ServerOption>
)

/**
 * Decides when a `<select>` option's playlist attribution window can close: after [quietMs]
 * without another playlist request, bounded by [maxWaitMs] from the first request.
 *
 * WebView request interception cannot carry a page-side generation token, so a request delayed
 * beyond the bounded window remains an accepted attribution edge rather than a correctness bug.
 */
internal class OptionAttributionPolicy(
    private val quietMs: Long = DEFAULT_QUIET_MS,
    private val maxWaitMs: Long = DEFAULT_MAX_WAIT_MS
) {
    private var firstAt = 0L
    private var lastAt = 0L
    private var active = false

    /** Records a playlist request and returns how long the caller should wait before advancing. */
    fun onPlaylist(now: Long): Long {
        if (!active) {
            active = true
            firstAt = now
        }
        lastAt = now
        return nextDelay(now)
    }

    fun shouldAdvance(now: Long): Boolean =
        active && (now - lastAt >= quietMs || now - firstAt >= maxWaitMs)

    fun nextDelay(now: Long): Long {
        if (!active) return 0L
        val due = minOf(lastAt + quietMs, firstAt + maxWaitMs)
        return (due - now).coerceAtLeast(0L)
    }

    fun reset() {
        firstAt = 0L
        lastAt = 0L
        active = false
    }

    private companion object {
        const val DEFAULT_QUIET_MS = 250L
        const val DEFAULT_MAX_WAIT_MS = 800L
    }
}

/**
 * Pure policy for finding and driving the nested server list many embed pages put behind a
 * `<select>`: the JavaScript the hidden WebView evaluates and the parser that reads its answer.
 */
internal object EmbedDomPolicy {

    /**
     * Returns a JSON array of `{index,id,name,options:[{index,label,value}]}` for selects that look
     * like server pickers: named like one or containing option values that look like page URLs.
     */
    const val PROBE_SERVER_SELECTS_JS =
        "(function(){" +
            "var out=[];var sels=document.querySelectorAll('select');" +
            "for(var i=0;i<sels.length;i++){" +
            "var s=sels[i];" +
            "var meta=((s.id||'')+' '+(s.name||'')+' '+(s.className||''));" +
            "var opts=[];" +
            "for(var j=0;j<s.options.length;j++){" +
            "var o=s.options[j];" +
            "var label=((o.textContent||o.text||'')+'').trim();" +
            "var value=((o.value||'')+'').trim();" +
            "if(!label&&!value)continue;" +
            "opts.push({index:j,label:label,value:value});}" +
            "var looksServer=/server|source|embed|mirror|host|provider|stream/i.test(meta);" +
            "var urlOption=opts.some(function(o){" +
            "return /^https?:|^\\/\\/|\\.m3u8|\\.mp4/i.test(o.value)});" +
            "if(looksServer||(opts.length>0&&urlOption)){" +
            "out.push({index:i,id:s.id||'',name:s.name||''," +
            "className:((s.className||'')+''),options:opts});" +
            "}}" +
            "return out;" +
            "})()"

    /** Selects one option and fires the events a framework listener usually waits for. */
    fun selectOptionJs(selectIndex: Int, optionIndex: Int): String = "(function(){" +
        "var s=document.querySelectorAll('select')[$selectIndex];" +
        "if(!s)return false;" +
        "var o=s.options[$optionIndex];" +
        "if(!o)return false;" +
        "s.selectedIndex=$optionIndex;" +
        "if(o.value)s.value=o.value;" +
        "try{s.dispatchEvent(new Event('input',{bubbles:true}));}catch(e){}" +
        "try{s.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}" +
        "try{if(o.click)o.click();}catch(e){}" +
        "try{var frame=document.querySelector('iframe#target,iframe#player,iframe');" +
        "if(frame){var src=o.value||'';" +
        "if(/^https?:|^\\/\\//.test(src))frame.src=src;}}catch(e){}" +
        "return true;" +
        "})()"

    fun parseServerSelects(raw: String?): List<ServerSelect> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return emptyList()
        val element =
            runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        val array =
            when (element) {
                is JsonArray -> element

                is JsonPrimitive -> {
                    // Some WebView builds hand back the JSON string quoted once more.
                    val inner = element.contentOrNull?.trim().orEmpty()
                    runCatching { Json.parseToJsonElement(inner) as? JsonArray }.getOrNull()
                        ?: return emptyList()
                }

                else -> return emptyList()
            }
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val options =
                (obj["options"] as? JsonArray).orEmpty().mapNotNull { option ->
                    val optionObj = option as? JsonObject ?: return@mapNotNull null
                    val index =
                        (optionObj["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                            ?: return@mapNotNull null
                    val label = (optionObj["label"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val value = (optionObj["value"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    ServerOption(index = index, label = label, value = value)
                }
            ServerSelect(
                index = (obj["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                    ?: return@mapNotNull null,
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                className = (obj["className"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                options = options
            )
        }
    }

    fun chooseServerSelect(selects: List<ServerSelect>): ServerSelect? = selects.sortedWith(
        compareBy(
            { if (looksLikeServerSelect(it)) 0 else 1 },
            { -it.options.size }
        )
    ).firstOrNull()

    fun optionLabel(select: ServerSelect, option: ServerOption): String {
        val label = option.label.trim()
        if (label.isNotEmpty()) return label
        val value = option.value.trim()
        if (value.isNotEmpty() && !value.startsWith("http") && !value.startsWith("//")) {
            return value
        }
        return "Server ${option.index + 1}"
    }

    /**
     * The current select's iframe source after an option change, for fingerprint-free diagnostics.
     * A cross-origin iframe still exposes its own `src` URL to the embedding page.
     */
    const val FRAME_SRC_JS =
        "(function(){" +
            "var f=document.querySelector('iframe#target,iframe#player,iframe');" +
            "if(!f)return '';" +
            "return (f.src||f.getAttribute('src')||'');" +
            "})()"

    /** Decodes the JSON string returned by `evaluateJavascript` for [FRAME_SRC_JS]. */
    fun parseFrameSrc(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val element = runCatching { Json.parseToJsonElement(text) }.getOrNull()
        val value = (element as? JsonPrimitive)?.contentOrNull ?: text.trim('"')
        return value.trim().takeIf { it.isNotEmpty() && it != "about:blank" }
    }

    private fun looksLikeServerSelect(select: ServerSelect): Boolean {
        val meta = "${select.id} ${select.name} ${select.className}"
        return SERVER_SELECT_NAME.containsMatchIn(meta)
    }

    private val SERVER_SELECT_NAME =
        Regex("server|source|embed|mirror|host|provider|stream", RegexOption.IGNORE_CASE)

    /**
     * True when an element looks like a real play control and not a close, consent, advertisement
     * or menu control. The label and class must carry a whole-word "play" token (so "display" is
     * not a match) and no denied action word.
     */
    fun isSafePlayControl(
        label: String,
        className: String,
        tag: String = "button",
        visible: Boolean = true
    ): Boolean {
        if (!visible) return false
        if (tag.equals("video", ignoreCase = true)) return false
        if (PLAY_DENY.containsMatchIn(label)) return false
        if (PLAY_DENY.containsMatchIn(className)) return false
        val meta = "$label $className"
        return PLAY_TOKEN.containsMatchIn(meta)
    }

    /**
     * Mutes and starts videos in the page and same-origin frames, then clicks one targeted play
     * control when its label/class carries a play token and no denied action. Cross-origin iframes
     * are left to their own autoplay; the old broad `button` click could hit close or consent
     * controls, so there is no fallback to arbitrary buttons.
     */
    fun playbackNudgeJs(): String = "(function(){" +
        "var deny=/$PLAY_DENY_PATTERN/i;" +
        "var play=/$PLAY_TOKEN_PATTERN/i;" +
        "function nudge(doc){" +
        "try{" +
        "var videos=doc.querySelectorAll('video');" +
        "for(var i=0;i<videos.length;i++){" +
        "var v=videos[i];" +
        "try{v.muted=true;v.volume=0;" +
        "if(v.play){var p=v.play();if(p&&p.catch)p.catch(function(){})}}catch(e){}" +
        "}" +
        "var nodes=doc.querySelectorAll('button,[role=button],[class*=play],[class*=Play]," +
        "[aria-label*=lay],[title*=lay],[data-testid*=play]');" +
        "for(var j=0;j<nodes.length;j++){" +
        "var el=nodes[j];" +
        "var label=((el.getAttribute&&(el.getAttribute('aria-label')||" +
        "el.getAttribute('title')))||'')+' '+((el.textContent||'').trim());" +
        "var cls=((el.className||'')+'');" +
        "var meta=label+' '+cls;" +
        "if(deny.test(meta)||!play.test(meta))continue;" +
        "if(el.disabled)continue;" +
        "var r=el.getBoundingClientRect?el.getBoundingClientRect():null;" +
        "if(r&&r.width<=0&&r.height<=0)continue;" +
        "try{el.click();}catch(e){}" +
        "break;" +
        "}" +
        "}catch(e){}" +
        "}" +
        "nudge(document);" +
        "var frames=document.querySelectorAll('iframe');" +
        "for(var k=0;k<frames.length;k++){" +
        "try{var d=frames[k].contentDocument;if(d)nudge(d);}catch(e){}" +
        "}" +
        "})()"

    val PLAYBACK_NUDGE_JS: String = playbackNudgeJs()

    private const val PLAY_DENY_PATTERN =
        "\\b(close|dismiss|consent|cookie|accept|decline|privacy|settings|menu|server|source|" +
            "episode|next|previous|prev|fullscreen|mute|volume|share|download|ad|ads|advert|" +
            "sponsor|promo|login|sign|language|subtitle|caption|cc|quality|audio|speed|rate|" +
            "pip|picture|replay|loop|watchlist|bookmark|pause|stop|rewind|forward|seek|skip)\\b"

    private const val PLAY_TOKEN_PATTERN = "(^|[^a-z])play([^a-z]|$)"

    private val PLAY_DENY = Regex(PLAY_DENY_PATTERN, RegexOption.IGNORE_CASE)
    private val PLAY_TOKEN = Regex(PLAY_TOKEN_PATTERN, RegexOption.IGNORE_CASE)
}
