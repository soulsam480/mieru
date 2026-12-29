package cx.miruro.app

import androidx.media3.common.Format
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.StreamQuality
import cx.miruro.app.ui.player.QualityChoice
import cx.miruro.app.ui.player.TrackCandidate
import cx.miruro.app.ui.player.buildQualitySheet
import cx.miruro.app.ui.player.qualitySourceIndex
import cx.miruro.app.ui.player.qualitySwitchIndex
import cx.miruro.app.ui.player.shouldResetQualityChoice
import cx.miruro.app.ui.player.videoLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quality sheet option mapping, dedup, sorting, selection and label sync without UI. */
class QualityOptionsTest {

    private fun stream(
        url: String,
        provider: String = "Main 1 · Miami",
        server: String = "Miami",
        quality: String = "",
        qualities: List<StreamQuality> = emptyList()
    ) = ResolvedStream(
        url = url,
        mimeHint = "hls",
        headers = emptyMap(),
        subtitles = emptyList(),
        provider = provider,
        server = server,
        quality = quality,
        qualities = qualities
    )

    private fun option(stream: ResolvedStream) =
        StreamOption(track = "embed", label = stream.provider, stream = stream)

    @Test
    fun video_labels_prefer_resolution_then_label_then_bitrate() {
        assertEquals("1080p", videoLabel(Format.Builder().setHeight(1080).build()))
        assertEquals(
            "HDR",
            videoLabel(Format.Builder().setLabel("HDR").setAverageBitrate(5_000_000).build())
        )
        assertEquals("1.5 Mbps", videoLabel(Format.Builder().setAverageBitrate(1_500_000).build()))
        assertEquals("900 kbps", videoLabel(Format.Builder().setAverageBitrate(900_000).build()))
        assertNull(videoLabel(Format.Builder().build()))
    }

    @Test
    fun quality_sheet_sorts_tracks_and_marks_the_actual_selected_index() {
        val tracks =
            listOf(
                TrackCandidate("video", 0, "720p", 720, 2_500_000),
                TrackCandidate("video", 1, "1080p", 1080, 5_000_000),
                TrackCandidate("video", 2, null, 2160, 0)
            )
        val master = stream("https://cdn.example/master.m3u8")
        val options = listOf(option(master))

        val auto = buildQualitySheet(tracks, master, options, QualityChoice.Auto)

        assertTrue(auto.showAuto)
        assertTrue(auto.autoSelected)
        assertEquals("Auto", auto.actionLabel)
        assertEquals(listOf("4K", "1080p", "720p"), auto.options.map { it.label })
        assertEquals(listOf(2, 1, 0), auto.options.map { it.track?.trackIndex })
        assertTrue(auto.options.none { it.selected })

        val picked =
            buildQualitySheet(
                tracks,
                master,
                options,
                QualityChoice.Track("video", 1, "1080p", 1080)
            )

        assertFalse(picked.autoSelected)
        assertEquals("1080p", picked.actionLabel)
        assertEquals(1, picked.options.count { it.selected })
        assertEquals(1080, picked.options.single { it.selected }.height)
    }

    @Test
    fun single_fixed_quality_hides_auto_and_shows_the_real_label() {
        val current = stream("https://cdn.example/video.m3u8", quality = "1080p")
        val model =
            buildQualitySheet(
                tracks = listOf(TrackCandidate("video", 0, null, 0, 0)),
                currentStream = current,
                options = listOf(option(current)),
                selection = QualityChoice.Auto
            )

        assertFalse(model.showAuto)
        assertFalse(model.autoSelected)
        assertEquals(listOf("1080p"), model.options.map { it.label })
        assertTrue(model.options.single().selected)
        assertEquals("1080p", model.actionLabel)
    }

    @Test
    fun url_qualities_merge_with_tracks_and_only_current_source_urls_are_listed() {
        val q1080 = StreamQuality("1080p", url = "https://cdn.example/1080.m3u8", height = 1080)
        val q720 = StreamQuality("720p", url = "https://cdn.example/720.m3u8", height = 720)
        val q480 = StreamQuality("480p", url = "https://cdn.example/480.m3u8", height = 480)
        val foreign =
            StreamQuality("2160p", url = "https://cdn.example/other.m3u8", height = 2160)
        val master =
            stream(
                "https://cdn.example/master.m3u8",
                qualities = listOf(q1080, q720, q480, foreign)
            )
        val options =
            listOf(
                option(master),
                option(
                    stream(
                        "https://cdn.example/1080.m3u8",
                        provider = "Main 1 · Miami · 1080p",
                        quality = "1080p",
                        qualities = listOf(q1080, q720, q480)
                    )
                ),
                option(
                    stream(
                        "https://cdn.example/720.m3u8",
                        provider = "Main 1 · Miami · 720p",
                        quality = "720p",
                        qualities = listOf(q1080, q720, q480)
                    )
                ),
                option(
                    stream(
                        "https://cdn.example/480.m3u8",
                        provider = "Main 1 · Miami · 480p",
                        quality = "480p",
                        qualities = listOf(q1080, q720, q480)
                    )
                ),
                option(
                    stream(
                        "https://cdn.example/other.m3u8",
                        provider = "Main 2 · Elsewhere",
                        server = "Elsewhere",
                        quality = "2160p"
                    )
                )
            )
        val tracks =
            listOf(
                TrackCandidate("video", 0, "1080p", 1080, 5_000_000),
                TrackCandidate("video", 1, "720p", 720, 2_500_000)
            )

        val model = buildQualitySheet(tracks, master, options, QualityChoice.Auto)

        assertEquals(listOf("1080p", "720p", "480p"), model.options.map { it.label })
        assertEquals(
            listOf("1080p", "720p", "480p"),
            model.options.map { it.displayLabel }.map {
                it.substringBefore(" ·")
            }
        )
        val merged = model.options.first()
        assertEquals("video", merged.track?.groupId)
        assertEquals(0, merged.track?.trackIndex)
        assertEquals("https://cdn.example/1080.m3u8", merged.url)
        assertEquals("5.0 Mbps", merged.supporting)
        assertTrue(model.showAuto)
        assertTrue(model.autoSelected)
        assertEquals("Auto", model.actionLabel)

        val picked480 =
            buildQualitySheet(
                tracks,
                master,
                options,
                QualityChoice.Url("https://cdn.example/480.m3u8", "480p")
            )
        assertFalse(picked480.autoSelected)
        assertEquals("480p", picked480.actionLabel)
        assertEquals("480p", picked480.options.single { it.selected }.label)
        assertNull(picked480.options.single { it.selected }.track)
    }

    @Test
    fun auto_returns_to_the_master_option_from_a_discrete_quality_url() {
        val q1080 = StreamQuality("1080p", url = "https://cdn.example/1080.m3u8", height = 1080)
        val q720 = StreamQuality("720p", url = "https://cdn.example/720.m3u8", height = 720)
        val master =
            stream(
                "https://cdn.example/master.m3u8",
                qualities = listOf(q1080, q720)
            )
        val discrete =
            stream(
                "https://cdn.example/1080.m3u8",
                provider = "Main 1 · Miami · 1080p",
                quality = "1080p",
                qualities = listOf(q1080, q720)
            )
        val options =
            listOf(
                option(master),
                option(discrete),
                option(
                    stream(
                        "https://cdn.example/720.m3u8",
                        provider = "Main 1 · Miami · 720p",
                        quality = "720p",
                        qualities = listOf(q1080, q720)
                    )
                )
            )
        val tracks = listOf(TrackCandidate("video", 0, "1080p", 1080, 0))

        val onDiscrete = buildQualitySheet(tracks, discrete, options, QualityChoice.Auto)
        assertTrue(onDiscrete.showAuto)
        assertFalse(onDiscrete.autoSelected)
        assertEquals("https://cdn.example/master.m3u8", onDiscrete.masterUrl)
        assertEquals("1080p", onDiscrete.actionLabel)
        assertEquals("1080p", onDiscrete.options.single { it.selected }.label)

        val onMaster = buildQualitySheet(tracks, master, options, QualityChoice.Auto)
        assertTrue(onMaster.autoSelected)
        assertTrue(onMaster.options.none { it.selected })
        assertEquals("Auto", onMaster.actionLabel)

        val afterPick =
            buildQualitySheet(
                tracks,
                discrete,
                options,
                QualityChoice.Url("https://cdn.example/1080.m3u8", "1080p")
            )
        assertEquals("1080p", afterPick.actionLabel)
        assertTrue(afterPick.options.single { it.selected }.selected)
    }

    @Test
    fun auto_labelled_quality_entries_do_not_create_duplicate_auto_rows() {
        val qualities =
            listOf(
                StreamQuality("Auto", url = "https://cdn.example/master.m3u8"),
                StreamQuality("Auto HLS", url = "https://cdn.example/master.m3u8?auto=1"),
                StreamQuality("auto-stream", url = "https://cdn.example/master.m3u8?auto=2"),
                StreamQuality("720p", url = "https://cdn.example/720.m3u8", height = 720),
                StreamQuality("486p", url = "https://cdn.example/486.m3u8", height = 486)
            )
        val master = stream("https://cdn.example/master.m3u8", qualities = qualities)
        val options =
            listOf(
                option(master),
                option(
                    stream(
                        "https://cdn.example/720.m3u8",
                        provider = "Main 1 · Miami · 720p",
                        quality = "720p",
                        qualities = qualities
                    )
                ),
                option(
                    stream(
                        "https://cdn.example/486.m3u8",
                        provider = "Main 1 · Miami · 486p",
                        quality = "486p",
                        qualities = qualities
                    )
                )
            )

        val model =
            buildQualitySheet(
                tracks = emptyList(),
                currentStream = master,
                options = options,
                selection = QualityChoice.Auto
            )

        assertTrue(model.showAuto)
        assertTrue(model.autoSelected)
        assertEquals(listOf("720p", "486p"), model.options.map { it.label })
        assertEquals(
            1,
            (if (model.showAuto) 1 else 0) +
                model.options.count { it.label.equals("Auto", ignoreCase = true) }
        )
        assertTrue(model.options.none { it.label.contains("auto", ignoreCase = true) })
    }

    @Test
    fun picking_the_current_quality_or_stream_does_not_switch_sources() {
        val master = stream("https://cdn.example/master.m3u8")
        val current = stream("https://cdn.example/720.m3u8")
        val options =
            listOf(
                option(master),
                option(current),
                option(stream("https://cdn.example/480.m3u8"))
            )

        assertNull(qualitySwitchIndex(options, 1, current, current.url))
        assertNull(qualitySwitchIndex(options, 0, current, current.url))
        assertEquals(0, qualitySwitchIndex(options, 1, current, master.url))
        assertNull(qualitySwitchIndex(options, 1, current, "https://cdn.example/missing.m3u8"))
    }

    @Test
    fun hls_master_qualities_without_resolution_are_not_dropped() {
        val current =
            stream(
                "https://cdn.example/master.m3u8",
                qualities =
                    listOf(
                        StreamQuality("1080p", height = 1080, bitrate = 5_000_000),
                        StreamQuality("1.0 Mbps", height = 0, bitrate = 1_000_000)
                    )
            )
        val model =
            buildQualitySheet(
                tracks = listOf(TrackCandidate("video", 0, "1080p", 1080, 5_000_000)),
                currentStream = current,
                options = listOf(option(current)),
                selection = QualityChoice.Auto
            )

        assertEquals(listOf("1080p", "1.0 Mbps"), model.options.map { it.label })
        assertEquals(1, model.options.count { it.label == "1080p" })
        assertTrue(model.options.first().track != null)
    }

    @Test
    fun quality_url_matching_prefers_the_current_source_lineage() {
        val current = stream("https://cdn.example/master.m3u8", provider = "Main 1 · Miami")
        val sameUrl = "https://cdn.example/shared.m3u8"
        val options =
            listOf(
                option(
                    stream(
                        sameUrl,
                        provider = "Main 2 · Elsewhere",
                        server = "Elsewhere"
                    )
                ),
                option(
                    stream(
                        sameUrl,
                        provider = "Main 1 · Miami · 720p",
                        quality = "720p"
                    )
                )
            )

        assertEquals(1, qualitySourceIndex(options, sameUrl, current))
        assertEquals(-1, qualitySourceIndex(options, "https://cdn.example/missing.m3u8", current))
        assertEquals(-1, qualitySourceIndex(options, "", current))
        assertEquals(
            -1,
            qualitySourceIndex(
                listOf(
                    option(
                        stream(
                            sameUrl,
                            provider = "Main 2 · Elsewhere",
                            server = "Elsewhere"
                        )
                    )
                ),
                sameUrl,
                current
            )
        )
    }

    @Test
    fun quality_choice_resets_for_new_episode_and_other_sources_but_keeps_quality_switch() {
        val picked = QualityChoice.Url("https://cdn.example/720.m3u8", "720p")

        assertTrue(
            shouldResetQualityChoice(
                newEpisode = true,
                sourceSwitched = false,
                newStreamUrl = "https://cdn.example/720.m3u8",
                choice = picked
            )
        )
        assertFalse(
            shouldResetQualityChoice(
                newEpisode = false,
                sourceSwitched = true,
                newStreamUrl = "https://cdn.example/720.m3u8",
                choice = picked
            )
        )
        assertTrue(
            shouldResetQualityChoice(
                newEpisode = false,
                sourceSwitched = true,
                newStreamUrl = "https://cdn.example/master.m3u8",
                choice = picked
            )
        )
        assertTrue(
            shouldResetQualityChoice(
                newEpisode = false,
                sourceSwitched = true,
                newStreamUrl = "https://cdn.example/master.m3u8",
                choice = QualityChoice.Track("video", 1, "1080p", 1080)
            )
        )
        assertTrue(
            shouldResetQualityChoice(
                newEpisode = false,
                sourceSwitched = true,
                newStreamUrl = "https://cdn.example/master.m3u8",
                choice = QualityChoice.Auto
            )
        )
    }
}
