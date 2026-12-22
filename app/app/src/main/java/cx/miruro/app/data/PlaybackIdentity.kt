package cx.miruro.app.data

/** Placeholder server used when a source is not split into inner servers. */
internal const val EMBED_SERVER = "embed"

/**
 * One canonical identity for a source everywhere it travels: options, cache, demand, handoff.
 * A blank inner server is normalized once here so raw and handoff forms never diverge.
 */
internal fun canonicalSourceId(provider: String, server: String, url: String): String =
    "$provider|${server.ifBlank { EMBED_SERVER }}|$url"
