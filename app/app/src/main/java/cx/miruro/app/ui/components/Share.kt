package cx.miruro.app.ui.components

import android.content.Context
import android.content.Intent

/** GitHub's latest-release link redirects to the newest Mieru release; no API call needed. */
const val MIERU_RELEASES_URL = "https://github.com/soulsam480/mieru/releases/latest"

/** One share path for detail, library, and app links, so the chooser and extras never drift. */
fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share"))
}

/** Invite text used by Settings → SHARE MIERU; always points at the latest release page. */
fun shareAppText(): String =
    "Try Mieru — anime, TV shows and movies for Android: $MIERU_RELEASES_URL"
