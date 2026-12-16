package io.github.seky443.librething.service.model

enum class BrowseKind { TRACK, ALBUM, ARTIST, PLAYLIST }

/** One row of a search result or of the user's playlist list: something that can be played. */
data class BrowseItem(
    val uri: String,
    val title: String,
    val subtitle: String,
    val kind: BrowseKind,
    /** Cover or portrait (https), null when Spotify has none -- e.g. a playlist without its own picture. */
    val imageUrl: String? = null,
    /** Number of items, known only for the user's library playlists. */
    val itemCount: Int? = null,
)

/** How a search request ended; the non-[Results] cases each need a different message. */
sealed interface SearchOutcome {
    data class Results(val items: List<BrowseItem>) : SearchOutcome

    /** The daemon answered 404: search isn't enabled in its config. */
    data object Disabled : SearchOutcome

    /** 204: no Spotify session yet. */
    data object NoSession : SearchOutcome

    /** 429: Spotify asked us to slow down. */
    data class RateLimited(val retryAfterSeconds: Int?) : SearchOutcome

    data object Failed : SearchOutcome
}
