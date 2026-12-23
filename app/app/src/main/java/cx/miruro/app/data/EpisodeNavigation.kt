package cx.miruro.app.data

/**
 * Nearest next/previous episode **within the list you hand it**, independent of list order. The
 * player passes the season on screen, keeping navigation from jumping back to season 1.
 */
internal fun nextEpisodeNumber(episodes: List<Episode>, current: Int): Int? =
    episodes.filter { it.number > current }.minByOrNull { it.number }?.number

internal fun previousEpisodeNumber(episodes: List<Episode>, current: Int): Int? =
    episodes.filter { it.number < current }.maxByOrNull { it.number }?.number
