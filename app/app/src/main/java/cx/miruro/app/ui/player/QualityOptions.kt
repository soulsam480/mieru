package cx.miruro.app.ui.player

import androidx.media3.common.Format
import androidx.media3.common.Tracks
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.StreamQuality
import cx.miruro.app.data.embed.isAutoQualityLabel
import cx.miruro.app.data.embed.normalizeProviderKey
import cx.miruro.app.data.embed.normalizeServerKey
import cx.miruro.app.data.embed.outerProviderLabel
import cx.miruro.app.data.embed.parseResolution
import cx.miruro.app.data.embed.qualityBitrateLabel
import cx.miruro.app.data.embed.qualityDisplayLabel
import cx.miruro.app.data.embed.qualityLabel

/** What the viewer picked in the Quality sheet. Only one branch can be active at a time. */
internal sealed interface QualityChoice {
    data object Auto : QualityChoice

    data class Track(
        val groupId: String,
        val trackIndex: Int,
        val label: String,
        val height: Int = 0
    ) : QualityChoice

    data class Url(val url: String, val label: String) : QualityChoice
}

internal data class QualityTrackTarget(val groupId: String, val trackIndex: Int)

internal data class TrackCandidate(
    val groupId: String,
    val trackIndex: Int,
    val label: String?,
    val height: Int = 0,
    val bitrate: Int = 0
)

internal data class QualityOption(
    val label: String,
    val supporting: String?,
    val height: Int = 0,
    val bitrate: Int = 0,
    val track: QualityTrackTarget? = null,
    val url: String? = null,
    val selected: Boolean = false
) {
    val displayLabel: String get() = qualityDisplayLabel(label, height)
}

internal data class QualitySheetModel(
    val showAuto: Boolean,
    val autoSelected: Boolean,
    val options: List<QualityOption>,
    val actionLabel: String,
    val masterUrl: String? = null
)

/** Resolution label first, then the format label, then bitrate; null when none are known. */
internal fun videoLabel(format: Format): String? {
    if (format.height > 0) return qualityLabel(format.height)
    format.label?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return qualityBitrateLabel(format.bitrate)
}

/** Every supported video track in every ExoPlayer video group, with its real track index. */
internal fun videoTrackCandidates(groups: List<Tracks.Group>): List<TrackCandidate> =
    groups.flatMap { group ->
        val groupId = group.mediaTrackGroup.id
        (0 until group.length).mapNotNull { index ->
            if (!group.isTrackSupported(index)) return@mapNotNull null
            val format =
                runCatching { group.getTrackFormat(index) }.getOrNull() ?: return@mapNotNull null
            TrackCandidate(
                groupId = groupId,
                trackIndex = index,
                label = videoLabel(format),
                height = format.height.takeIf { it > 0 } ?: 0,
                bitrate = format.bitrate.takeIf { it > 0 } ?: 0
            )
        }
    }

internal fun qualitySheetModel(
    groups: List<Tracks.Group>,
    currentStream: ResolvedStream?,
    options: List<StreamOption>,
    selection: QualityChoice
): QualitySheetModel =
    buildQualitySheet(videoTrackCandidates(groups), currentStream, options, selection)

private data class QualityCandidate(
    var label: String,
    var height: Int,
    var bitrate: Int,
    var track: QualityTrackTarget? = null,
    var url: String? = null
)

private data class QualityFallback(val label: String, val height: Int)

/** Pure option builder so track/URL mapping, dedup, sorting and selection can be tested. */
internal fun buildQualitySheet(
    tracks: List<TrackCandidate>,
    currentStream: ResolvedStream?,
    options: List<StreamOption>,
    selection: QualityChoice
): QualitySheetModel {
    val fallback = streamQualityFallback(currentStream)
    val merged = ArrayList<QualityCandidate>()
    var addedTracks = 0
    tracks.forEach { track ->
        val rawLabel = track.label?.trim()?.takeIf { it.isNotEmpty() }
        var label = rawLabel
        var height = track.height.takeIf { it > 0 } ?: 0
        var bitrate = track.bitrate.takeIf { it > 0 } ?: 0
        if (label == null && height == 0 && bitrate == 0 && tracks.size == 1) {
            label = fallback?.label ?: "Default"
            if (height == 0) height = fallback?.height ?: 0
        }
        if (label == null && height > 0) label = qualityLabel(height)
        if (label == null && bitrate > 0) label = qualityBitrateLabel(bitrate)
        if (label == null) return@forEach
        if (height == 0) height = parseResolution(label)?.second ?: 0
        addedTracks += 1
        mergeQualityCandidate(
            merged,
            QualityCandidate(
                label = label,
                height = height,
                bitrate = bitrate,
                track = QualityTrackTarget(track.groupId, track.trackIndex)
            )
        )
    }

    currentStream?.qualities.orEmpty().forEach { quality ->
        val label =
            quality.label.trim().takeIf { it.isNotEmpty() }
                ?: qualityLabel(quality.height).takeIf { it.isNotEmpty() }
                ?: qualityBitrateLabel(quality.bitrate)
                ?: return@forEach
        if (isAutoQualityLabel(quality.label) || isAutoQualityLabel(label)) return@forEach
        val height =
            quality.height.takeIf { it > 0 } ?: parseResolution(label)?.second ?: 0
        val bitrate = quality.bitrate.takeIf { it > 0 } ?: 0
        val url =
            if (quality.url.isNotBlank()) {
                val index = qualitySourceIndex(options, quality.url, currentStream)
                if (index < 0) return@forEach
                options[index].stream.url
            } else {
                null
            }
        mergeQualityCandidate(
            merged,
            QualityCandidate(label = label, height = height, bitrate = bitrate, url = url)
        )
    }

    val sorted = merged.sortedWith(qualityOrder)
    val masterUrl = masterOptionUrl(options, currentStream)
    val adaptive = addedTracks > 1
    val showAuto = adaptive || (masterUrl != null && sorted.size > 1) || sorted.isEmpty()
    val currentIsAdaptive =
        currentStream == null ||
            isMasterStream(currentStream) ||
            (masterUrl != null && masterUrl == currentStream.url) ||
            adaptive
    val autoSelected = showAuto && selection is QualityChoice.Auto && currentIsAdaptive
    val selectedIndex =
        when {
            selection is QualityChoice.Auto ->
                if (autoSelected) {
                    null
                } else {
                    currentOptionIndex(sorted, currentStream, fallback)
                }

            selection is QualityChoice.Track -> {
                sorted
                    .indexOfFirst {
                        it.track == QualityTrackTarget(selection.groupId, selection.trackIndex)
                    }
                    .takeIf { it >= 0 }
                    ?: sorted
                        .indexOfFirst {
                            it.track != null &&
                                it.label.equals(selection.label, ignoreCase = true) &&
                                (selection.height <= 0 || it.height == selection.height)
                        }
                        .takeIf { it >= 0 }
            }

            selection is QualityChoice.Url ->
                sorted.indexOfFirst { it.url == selection.url }.takeIf { it >= 0 }

            else -> null
        }
    val actionLabel =
        when {
            selection is QualityChoice.Track -> selection.label
            selection is QualityChoice.Url -> selection.label
            autoSelected -> "Auto"
            selectedIndex != null -> sorted[selectedIndex].label
            fallback != null -> fallback.label
            else -> "Auto"
        }
    val optionsModel =
        sorted.mapIndexed { index, candidate ->
            val bitrateText =
                qualityBitrateLabel(candidate.bitrate)
                    ?.takeIf { !candidate.label.contains(it, ignoreCase = true) }
            QualityOption(
                label = candidate.label,
                supporting = bitrateText,
                height = candidate.height,
                bitrate = candidate.bitrate,
                track = candidate.track,
                url = candidate.url,
                selected = index == selectedIndex
            )
        }
    return QualitySheetModel(
        showAuto = showAuto,
        autoSelected = autoSelected,
        options = optionsModel,
        actionLabel = actionLabel,
        masterUrl = masterUrl
    )
}

/** Index of the playable option for a server quality URL, preferring the current source. */
internal fun qualitySourceIndex(
    options: List<StreamOption>,
    url: String,
    current: ResolvedStream?
): Int {
    if (url.isBlank()) return -1
    val matches = options.withIndex().filter { it.value.stream.url == url }
    if (matches.isEmpty()) return -1
    if (current != null) {
        return matches.firstOrNull { sameSourceLineage(it.value.stream, current) }?.index ?: -1
    }
    return matches.first().index
}

/** True for an adaptive/master stream rather than one fixed discrete quality. */
internal fun isMasterStream(stream: ResolvedStream): Boolean =
    stream.quality.isBlank() || isAutoQualityLabel(stream.quality)

/** Option index to switch to, or null when the URL is already the current playable stream. */
internal fun qualitySwitchIndex(
    options: List<StreamOption>,
    selectedSource: Int,
    current: ResolvedStream?,
    url: String
): Int? {
    val index = qualitySourceIndex(options, url, current)
    if (index < 0 || index == selectedSource) return null
    if (!current?.url.isNullOrBlank() && current.url == options[index].stream.url) return null
    return index
}

/** Only a source switch to another source loses a manual quality pick. */
internal fun shouldResetQualityChoice(
    newEpisode: Boolean,
    sourceSwitched: Boolean,
    newStreamUrl: String?,
    choice: QualityChoice
): Boolean {
    if (newEpisode) return true
    if (!sourceSwitched) return false
    val pickedUrl = choice as? QualityChoice.Url
    return pickedUrl == null || pickedUrl.url != newStreamUrl
}

private fun mergeQualityCandidate(
    existing: MutableList<QualityCandidate>,
    candidate: QualityCandidate
) {
    val match = existing.firstOrNull { sameQuality(it, candidate) }
    if (match == null) {
        existing += candidate
        return
    }
    if (match.track == null) match.track = candidate.track
    if (match.url == null && !candidate.url.isNullOrBlank()) match.url = candidate.url
    if (match.height == 0 && candidate.height > 0) match.height = candidate.height
    if (match.bitrate == 0 && candidate.bitrate > 0) match.bitrate = candidate.bitrate
    if (match.label.isBlank() && candidate.label.isNotBlank()) match.label = candidate.label
}

private fun sameQuality(a: QualityCandidate, b: QualityCandidate): Boolean {
    if (!a.url.isNullOrBlank() && a.url == b.url) return true
    if (a.track != null && a.track == b.track) return true
    if (!a.label.equals(b.label, ignoreCase = true)) return false
    if (a.height > 0 && b.height > 0) {
        return a.height == b.height &&
            (a.bitrate == 0 || b.bitrate == 0 || a.bitrate == b.bitrate)
    }
    if (a.height > 0 || b.height > 0) return false
    if (a.bitrate > 0 && b.bitrate > 0) return a.bitrate == b.bitrate
    return true
}

private val qualityOrder =
    compareByDescending<QualityCandidate> { it.height }
        .thenByDescending { it.bitrate }
        .thenBy { it.label.lowercase() }

private fun streamQualityFallback(stream: ResolvedStream?): QualityFallback? {
    val raw = stream?.quality?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parsed = parseResolution(raw) ?: return QualityFallback(raw, 0)
    return QualityFallback(parsed.first, parsed.second)
}

private fun currentOptionIndex(
    options: List<QualityCandidate>,
    currentStream: ResolvedStream?,
    fallback: QualityFallback?
): Int? {
    val url = currentStream?.url
    if (!url.isNullOrBlank()) {
        options.indexOfFirst { it.url == url }.takeIf { it >= 0 }?.let { return it }
    }
    val label = fallback?.label
    if (!label.isNullOrBlank()) {
        options.indexOfFirst { it.label.equals(label, ignoreCase = true) }
            .takeIf { it >= 0 }
            ?.let { return it }
    }
    return if (options.size == 1) 0 else null
}

private fun masterOptionUrl(options: List<StreamOption>, current: ResolvedStream?): String? {
    if (current == null) return null
    if (isMasterStream(current) && current.url.isNotBlank()) return current.url
    return options
        .asSequence()
        .map { it.stream }
        .filter { sameSourceLineage(it, current) && isMasterStream(it) }
        .map { it.url }
        .firstOrNull { it.isNotBlank() }
}

private fun sameSourceLineage(a: ResolvedStream, b: ResolvedStream): Boolean =
    normalizeServerKey(a.server) == normalizeServerKey(b.server) &&
        providerBaseKey(a) == providerBaseKey(b)

private fun providerBaseKey(stream: ResolvedStream): String = if (stream.providerId.isNotBlank()) {
    normalizeProviderKey(stream.providerId)
} else {
    normalizeProviderKey(outerProviderLabel(stream.provider))
}
