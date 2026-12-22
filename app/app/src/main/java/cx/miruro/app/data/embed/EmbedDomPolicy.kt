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

    private fun looksLikeServerSelect(select: ServerSelect): Boolean {
        val meta = "${select.id} ${select.name} ${select.className}"
        return SERVER_SELECT_NAME.containsMatchIn(meta)
    }

    private val SERVER_SELECT_NAME =
        Regex("server|source|embed|mirror|host|provider|stream", RegexOption.IGNORE_CASE)
}
