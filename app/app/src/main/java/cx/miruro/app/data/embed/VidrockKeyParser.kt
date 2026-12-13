package cx.miruro.app.data.embed

import java.util.Base64

/**
 * Finds the AES-GCM key vidrock's bundle uses to decrypt its provider URLs. The bundle is minified
 * and its identifiers change per deploy, so the key is found by shape: the `importKey` call that
 * asks for AES-GCM decrypt is preceded by a helper applied to a string constant. That constant is
 * the key material, either hex or base64url.
 */
internal object VidrockKeyParser {

    fun findKey(bundle: String): ByteArray? {
        for (call in IMPORT_KEY.findAll(bundle)) {
            val window =
                bundle.substring(call.range.first, minOf(bundle.length, call.range.first + 400))
            if (!window.contains("AES-GCM") || !window.contains("decrypt")) continue

            val head = bundle.substring(maxOf(0, call.range.first - 2000), call.range.first)
            for (helper in HELPER_CALL.findAll(head).toList().asReversed()) {
                val constant = helper.groupValues[2]
                val assignment =
                    Regex("\\b" + Regex.escape(constant) + "\\s*=\\s*\"([^\"]{16,128})\"")
                        .find(bundle) ?: continue
                val key = decodeKeyMaterial(assignment.groupValues[1]) ?: continue
                if (key.size in KEY_SIZES) return key
            }
        }
        return null
    }

    /** Every literal shaped like key material, for when minification hides the helper call. */
    fun candidates(bundle: String): List<ByteArray> = KEY_LITERAL.findAll(bundle)
        .map { it.groupValues[1] }
        .distinct()
        .mapNotNull(::decodeKeyMaterial)
        .filter { it.size in KEY_SIZES }
        .toList()

    fun decodeKeyMaterial(raw: String): ByteArray? = runCatching {
        if (raw.length % 2 == 0 && raw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            hexToBytes(raw)
        } else {
            base64Url(raw)
        }
    }.getOrNull()

    fun base64Url(raw: String): ByteArray {
        val padded = raw + "=".repeat((4 - raw.length % 4) % 4)
        return Base64.getUrlDecoder().decode(padded)
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { index ->
        hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }

    private val IMPORT_KEY = Regex("crypto\\.subtle\\.importKey\\(")
    private val HELPER_CALL = Regex("([A-Za-z_$][\\w$]*)\\(([A-Za-z_$][\\w$]*)\\)")
    private val KEY_LITERAL = Regex("\"([0-9a-fA-F]{64}|[0-9A-Za-z_-]{43,44})\"")
    private val KEY_SIZES = setOf(16, 24, 32)
}
