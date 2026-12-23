package cx.miruro.app.data.embed

import kotlinx.coroutines.CancellationException

/** Result of a bounded first-payload check for an HLS playlist. */
internal data class HlsSegmentCheck(
    val accepted: Boolean,
    val reason: String = "",
    val status: Int? = null,
    val bytes: Int = 0
)

/** The first payload URI in a media playlist, with whether the playlist uses fMP4 EXT-X-MAP. */
internal data class HlsSegmentTarget(val url: String, val fmp4: Boolean)

/**
 * Checks the first payload of an HLS playlist so placeholder image or JSON segments do not pass
 * as healthy sources. At most one variant playlist fetch and one ranged segment fetch happen per
 * candidate; DASH manifests and non-HLS responses are left to the manifest checks.
 */
internal class HlsSegmentValidator(private val fetch: StreamHttpFetcher) {

    suspend fun validate(
        manifestBody: String,
        manifestUrl: String,
        headers: Map<String, String>
    ): HlsSegmentCheck {
        if (!isHlsManifestBody(manifestBody)) return HlsSegmentCheck(true, "not-hls")
        if (hasEncryptedHlsKey(manifestBody)) return HlsSegmentCheck(true, "encrypted-skip")
        val mediaBody: String
        val mediaUrl: String
        if (manifestBody.contains(STREAM_INF, ignoreCase = true)) {
            val variantUrl =
                parseHlsVariants(manifestBody, manifestUrl).firstOrNull()?.url
                    ?: return HlsSegmentCheck(true, "no-variant-uri")
            val variant =
                fetchSafely(
                    variantUrl,
                    headers,
                    rangeBytes = null,
                    maxBytes = MAX_PLAYLIST_BODY_BYTES
                )
                    ?: return HlsSegmentCheck(false, "variant-fetch-failed")
            if (variant.code !in 200..299) {
                return HlsSegmentCheck(
                    accepted = false,
                    reason = "variant-status-${variant.code}",
                    status = variant.code,
                    bytes = variant.bytes.size
                )
            }
            val variantBody = variant.bytes.decodeToString()
            if (!isHlsManifestBody(variantBody)) {
                return HlsSegmentCheck(
                    accepted = false,
                    reason = "variant-not-hls",
                    status = variant.code,
                    bytes = variant.bytes.size
                )
            }
            if (hasEncryptedHlsKey(variantBody)) return HlsSegmentCheck(true, "encrypted-skip")
            if (variantBody.contains(STREAM_INF, ignoreCase = true)) {
                return HlsSegmentCheck(true, "nested-master-skip")
            }
            mediaBody = variantBody
            mediaUrl = variant.finalUrl.ifBlank { variantUrl }
        } else {
            mediaBody = manifestBody
            mediaUrl = manifestUrl
        }
        val target = findHlsSegmentTarget(mediaBody, mediaUrl)
            ?: return HlsSegmentCheck(true, "no-segment-uri")
        val segment =
            fetchSafely(
                target.url,
                headers,
                rangeBytes = SEGMENT_RANGE_BYTES,
                maxBytes = SEGMENT_RANGE_BYTES
            )
                ?: return HlsSegmentCheck(false, "segment-fetch-failed")
        if (segment.code !in 200..299) {
            return HlsSegmentCheck(
                accepted = false,
                reason = "segment-status-${segment.code}",
                status = segment.code,
                bytes = segment.bytes.size
            )
        }
        return validatePayload(segment.bytes, target.fmp4).copy(status = segment.code)
    }

    private suspend fun fetchSafely(
        url: String,
        headers: Map<String, String>,
        rangeBytes: Int?,
        maxBytes: Int
    ): StreamHttpResponse? = try {
        fetch.fetch(url, headers, rangeBytes, maxBytes)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }
}

internal fun findHlsSegmentTarget(body: String, baseUrl: String): HlsSegmentTarget? {
    var mapUri: String? = null
    var pendingExtinf = false
    val hasMap = body.contains(EXT_X_MAP, ignoreCase = true)
    for (line in body.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.startsWith(EXT_X_MAP, ignoreCase = true)) {
            val attributes =
                if (trimmed.contains(':')) {
                    parseHlsAttributes(trimmed.substringAfter(':'))
                } else {
                    emptyMap()
                }
            val uri = attributes["URI"]
            if (!uri.isNullOrBlank() && mapUri == null) {
                mapUri = resolveUrl(baseUrl, uri)
            }
            continue
        }
        if (trimmed.startsWith("#EXTINF", ignoreCase = true)) {
            pendingExtinf = true
            continue
        }
        if (trimmed.startsWith("#")) continue
        if (pendingExtinf) {
            val resolved = resolveUrl(baseUrl, trimmed)
            if (resolved != null) return HlsSegmentTarget(resolved, fmp4 = hasMap)
        }
    }
    return mapUri?.let { HlsSegmentTarget(it, fmp4 = true) }
}

internal fun hasEncryptedHlsKey(body: String): Boolean {
    for (line in body.lineSequence()) {
        val trimmed = line.trim()
        val attributes =
            when {
                trimmed.startsWith("#EXT-X-KEY:", ignoreCase = true) ->
                    trimmed.substringAfter(':')

                trimmed.startsWith("#EXT-X-SESSION-KEY:", ignoreCase = true) ->
                    trimmed.substringAfter(':')

                else -> continue
            }
        val method =
            parseHlsAttributes(attributes)["METHOD"]?.trim()?.uppercase().orEmpty()
        if (method.isNotEmpty() && method != "NONE") return true
    }
    return false
}

private fun validatePayload(bytes: ByteArray, fmp4: Boolean): HlsSegmentCheck {
    if (bytes.isEmpty()) return HlsSegmentCheck(false, "segment-empty", bytes = 0)
    if (isPlaceholderImage(bytes)) {
        return HlsSegmentCheck(false, "placeholder-image", bytes = bytes.size)
    }
    if (looksLikeErrorText(bytes)) {
        return HlsSegmentCheck(false, "error-body", bytes = bytes.size)
    }
    if (isPrintableText(bytes)) {
        return HlsSegmentCheck(false, "text-body", bytes = bytes.size)
    }
    if ((bytes[0].toInt() and 0xFF) == MPEG_TS_SYNC) {
        return if (isMpegTsPayload(bytes)) {
            HlsSegmentCheck(true, "mpegts", bytes = bytes.size)
        } else {
            HlsSegmentCheck(false, "invalid-mpegts", bytes = bytes.size)
        }
    }
    if (looksLikeBmffBox(bytes)) {
        return if (isIsoBmffPayload(bytes)) {
            HlsSegmentCheck(true, "bmff", bytes = bytes.size)
        } else {
            HlsSegmentCheck(false, "invalid-bmff", bytes = bytes.size)
        }
    }
    return HlsSegmentCheck(true, if (fmp4) "fmp4-binary" else "binary", bytes = bytes.size)
}

private fun looksLikeBmffBox(bytes: ByteArray): Boolean {
    if (bytes.size < MIN_BMFF_BOX_BYTES) return false
    return bmffBoxType(bytes) in ISO_BMFF_BOXES
}

private fun bmffBoxType(bytes: ByteArray): String =
    bytes.copyOfRange(4, 8).decodeToString().lowercase()

internal fun isMpegTsPayload(bytes: ByteArray): Boolean {
    if (bytes.size < MIN_MPEG_TS_BYTES) return false
    if (isPrintableText(bytes)) return false
    if ((bytes[0].toInt() and 0xFF) != MPEG_TS_SYNC) return false
    var offset = MPEG_TS_PACKET_BYTES
    var checked = 0
    while (offset < bytes.size && checked < MAX_MPEG_TS_PACKETS_CHECKED) {
        if ((bytes[offset].toInt() and 0xFF) != MPEG_TS_SYNC) return false
        offset += MPEG_TS_PACKET_BYTES
        checked += 1
    }
    return true
}

internal fun isIsoBmffPayload(bytes: ByteArray): Boolean {
    if (bytes.size < MIN_BMFF_BOX_BYTES) return false
    if (isPrintableText(bytes)) return false
    val boxSize = unsignedInt(bytes, 0)
    if (boxSize != 0L && boxSize < MIN_BMFF_BOX_BYTES) return false
    val boxType = bmffBoxType(bytes)
    if (boxType !in ISO_BMFF_BOXES) return false
    if (boxType in SMALL_BMFF_BOXES && boxSize > MAX_SMALL_BMFF_BOX_BYTES) return false
    return true
}

private fun unsignedInt(bytes: ByteArray, offset: Int): Long =
    ((bytes[offset].toLong() and 0xFF) shl 24) or
        ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
        ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
        (bytes[offset + 3].toLong() and 0xFF)

internal fun isPlaceholderImage(bytes: ByteArray): Boolean {
    if (startsWithBytes(bytes, PNG_MAGIC)) return true
    if (startsWithBytes(bytes, JPEG_MAGIC)) return true
    if (
        startsWithBytes(bytes, GIF87_MAGIC) ||
        startsWithBytes(bytes, GIF89_MAGIC) ||
        startsWithBytes(bytes, GIF_SHORT_MAGIC)
    ) {
        return true
    }
    return bytes.size >= 12 &&
        startsWithAscii(bytes, 0, "RIFF") &&
        startsWithAscii(bytes, 8, "WEBP")
}

private fun looksLikeErrorText(bytes: ByteArray): Boolean {
    val start = skipBomAndWhitespace(bytes)
    if (start >= bytes.size) return false
    val first = bytes[start].toInt() and 0xFF
    return first == '<'.code || first == '{'.code || first == '['.code
}

private fun isPrintableText(bytes: ByteArray): Boolean {
    val start = skipBomAndWhitespace(bytes)
    if (start >= bytes.size) return true
    val limit = minOf(bytes.size, start + 64)
    for (index in start until limit) {
        val value = bytes[index].toInt() and 0xFF
        val printable = value in 32..126 || value == 9 || value == 10 || value == 13
        if (!printable) return false
    }
    return true
}

private fun skipBomAndWhitespace(bytes: ByteArray): Int {
    var index = 0
    if (
        bytes.size >= 3 &&
        (bytes[0].toInt() and 0xFF) == 0xEF &&
        (bytes[1].toInt() and 0xFF) == 0xBB &&
        (bytes[2].toInt() and 0xFF) == 0xBF
    ) {
        index = 3
    }
    while (index < bytes.size && index < 16) {
        val value = bytes[index].toInt() and 0xFF
        if (value == 9 || value == 10 || value == 13 || value == 32) {
            index += 1
        } else {
            break
        }
    }
    return index
}

private fun startsWithBytes(bytes: ByteArray, prefix: ByteArray): Boolean {
    if (bytes.size < prefix.size) return false
    for (index in prefix.indices) {
        if ((bytes[index].toInt() and 0xFF) != (prefix[index].toInt() and 0xFF)) return false
    }
    return true
}

private fun startsWithAscii(bytes: ByteArray, offset: Int, text: String): Boolean {
    if (bytes.size < offset + text.length) return false
    for (index in text.indices) {
        if ((bytes[offset + index].toInt() and 0xFF) != text[index].code) return false
    }
    return true
}

private const val EXT_X_MAP = "#EXT-X-MAP"
private const val STREAM_INF = "#EXT-X-STREAM-INF"
private const val SEGMENT_RANGE_BYTES = 2048
private const val MPEG_TS_SYNC = 0x47
private const val MPEG_TS_PACKET_BYTES = 188
private const val MIN_MPEG_TS_BYTES = 4
private const val MAX_MPEG_TS_PACKETS_CHECKED = 16
private const val MIN_BMFF_BOX_BYTES = 8
private const val MAX_SMALL_BMFF_BOX_BYTES = 4096L
private val ISO_BMFF_BOXES = setOf("ftyp", "moov", "styp", "moof", "mdat", "sidx")
private val SMALL_BMFF_BOXES = setOf("ftyp", "styp")
private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
private val GIF87_MAGIC = "GIF87a".encodeToByteArray()
private val GIF89_MAGIC = "GIF89a".encodeToByteArray()
private val GIF_SHORT_MAGIC = "GIF8".encodeToByteArray()
