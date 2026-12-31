package cx.miruro.app

import android.app.Application
import cx.miruro.app.data.AutoSkipStore
import cx.miruro.app.data.FranchiseStore
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.PlaybackPrefsStore
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.SourceStore
import cx.miruro.app.data.StyleStore
import cx.miruro.app.data.ThemeModeStore
import cx.miruro.app.data.UpdateChecker
import cx.miruro.app.data.UpdateDismissStore
import cx.miruro.app.data.WatchlistStore
import cx.miruro.app.data.embed.MirrorRankStore
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.oneshows.OneShowsStore
import java.io.File

class MiruroApp : Application() {
    lateinit var sources: SourceStore
        private set
    val franchises = FranchiseStore()
    lateinit var updates: UpdateChecker
        private set
    lateinit var updateDismiss: UpdateDismissStore
        private set
    lateinit var api: MiruroApi
        private set
    lateinit var oneShows: OneShowsApi
        private set
    lateinit var oneShowsSource: OneShowsStore
        private set
    lateinit var progress: ProgressStore
        private set
    lateinit var styles: StyleStore
        private set
    lateinit var prefs: PlaybackPrefsStore
        private set
    lateinit var autoSkip: AutoSkipStore
        private set
    lateinit var watchlist: WatchlistStore
        private set
    lateinit var theme: ThemeModeStore
        private set

    override fun onCreate() {
        super.onCreate()
        sources =
            SourceStore(
                file = File(filesDir, "sources.json"),
                legacyFile = File(filesDir, "endpoint.txt")
            )
        api = MiruroApi(sources)
        oneShowsSource = OneShowsStore(File(filesDir, "oneshows.json"))
        oneShows = OneShowsApi { oneShowsSource.site() }
        progress = ProgressStore(File(filesDir, "progress.json"))
        styles = StyleStore(File(filesDir, "subtitle-style.json"))
        prefs = PlaybackPrefsStore(File(filesDir, "track-preference.txt"))
        autoSkip = AutoSkipStore(File(filesDir, "auto-skip.json"))
        watchlist = WatchlistStore(File(filesDir, "watchlist.json"))
        theme = ThemeModeStore(File(filesDir, "theme.json"))
        ResolvedPlaybackCache.attach(File(filesDir, "resolved-playback.json"))
        MirrorRankStore.attach(File(filesDir, "mirror-rank.json"))
        updates = UpdateChecker(this)
        updateDismiss = UpdateDismissStore(File(filesDir, "update-dismissed.json"))
        updates.checkInBackground(
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
            )
        )
    }
}
