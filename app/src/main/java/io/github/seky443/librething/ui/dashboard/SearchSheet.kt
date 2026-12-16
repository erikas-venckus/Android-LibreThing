package io.github.seky443.librething.ui.dashboard

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.seky443.librething.R
import io.github.seky443.librething.service.model.BrowseItem
import io.github.seky443.librething.service.model.BrowseKind
import io.github.seky443.librething.service.model.SearchOutcome
import io.github.seky443.librething.util.UserInteraction
import io.github.seky443.librething.util.reportsUserInteraction

private enum class SearchMode(val kind: BrowseKind?) {
    TRACKS(BrowseKind.TRACK),
    ALBUMS(BrowseKind.ALBUM),
    ARTISTS(BrowseKind.ARTIST),
    PLAYLISTS(BrowseKind.PLAYLIST),

    /** Not a search: the user's own library playlists, where they can also be created/removed. */
    MINE(null),
}

private sealed interface ResultsState {
    data object Idle : ResultsState
    data object Loading : ResultsState
    data class Items(val items: List<BrowseItem>) : ResultsState
    data class Message(val textRes: Int, val failed: Boolean = false) : ResultsState
}

/** Bottom sheet with both parts of [SearchPanel]. */
@Composable
fun SearchSheet(viewModel: DashboardViewModel, onDismiss: () -> Unit) {
    ListSheet(onDismiss) {
        SheetTitle(R.string.search_title)
        SearchPanel(viewModel, catalog = true, library = true, onDismiss = onDismiss)
    }
}

/**
 * Finding something to play ([catalog] search, one result type at a time) and managing the user's
 * own playlists ([library]: list, create, remove); at least one of the two. Tapping a result plays
 * it and calls [onDismiss].
 *
 * Searches run only when the user submits the query, not per keystroke: each one is a request to
 * Spotify that runs to the end even if abandoned.
 */
@Composable
internal fun SearchPanel(viewModel: DashboardViewModel, catalog: Boolean, library: Boolean, onDismiss: () -> Unit) {
    val modes = SearchMode.entries.filter { if (it.kind == null) library else catalog }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var mode by remember { mutableStateOf(modes.first()) }
    var query by remember { mutableStateOf("") }
    // What the results are for: follows submits and tab switches, not each keystroke.
    var submitted by remember { mutableStateOf("") }
    // Bumped to run the same load again (a resubmit, or after changing the library).
    var reload by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<ResultsState>(ResultsState.Idle) }
    var loadedFor by remember { mutableStateOf<Pair<SearchMode, String>?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<BrowseItem?>(null) }
    // Creating and removing playlists take dialogs and a keyboard, which the screensaver lacks.
    val editable = LocalScreensaverHost.current == null

    fun toast(messageRes: Int) = Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()

    // A newer tab or query cancels the load in flight, so a slow answer can't land under it.
    LaunchedEffect(mode, submitted, reload) {
        val kind = mode.kind
        if (kind != null && submitted.isBlank()) {
            results = ResultsState.Idle
            loadedFor = null
            return@LaunchedEffect
        }
        // Reloading the list already shown (after create/remove) keeps it up meanwhile.
        if (loadedFor != mode to submitted) results = ResultsState.Loading
        results = if (kind == null) {
            viewModel.libraryPlaylists()?.let { ResultsState.Items(it) }
                ?: ResultsState.Message(R.string.playlists_load_failed, failed = true)
        } else {
            viewModel.search(kind, submitted).toResultsState()
        }
        loadedFor = mode to submitted
    }

    Column(Modifier.fillMaxSize()) {
        if (modes.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                modes.forEach { entry ->
                    FilterChip(
                        selected = mode == entry,
                        onClick = {
                            mode = entry
                            if (entry.kind != null) submitted = query.trim() else focusManager.clearFocus()
                        },
                        label = { Text(stringResource(entry.labelRes())) },
                    )
                }
            }
        }

        if (mode.kind != null) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it.take(MAX_QUERY_LENGTH)
                    UserInteraction.happened()
                },
                placeholder = { Text(stringResource(R.string.search_query_label)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (query.isEmpty()) null else ({
                    IconButton(onClick = {
                        query = ""
                        submitted = ""
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.search_clear))
                    }
                }),
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (query.isNotBlank()) {
                        submitted = query.trim()
                        reload++
                        focusManager.clearFocus()
                    }
                }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (val state = results) {
                ResultsState.Idle -> SheetMessage(Icons.Filled.Search, R.string.search_hint_type)
                ResultsState.Loading -> SheetLoading()
                is ResultsState.Message -> SheetMessage(
                    if (state.failed) Icons.Filled.ErrorOutline else Icons.Filled.Search,
                    state.textRes,
                )
                is ResultsState.Items -> PagedLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    if (mode == SearchMode.MINE) {
                        if (editable) item {
                            MediaRow(
                                title = stringResource(R.string.playlists_new),
                                subtitle = null,
                                imageUrl = null,
                                placeholder = Icons.Filled.Add,
                                onClick = { showCreate = true },
                            )
                        }
                        if (state.items.isEmpty()) {
                            item {
                                SheetMessage(Icons.Filled.LibraryMusic, R.string.playlists_empty, Modifier.fillMaxWidth())
                            }
                        }
                    }
                    items(state.items, key = { it.uri }) { item ->
                        BrowseRow(
                            item = item,
                            onPlay = {
                                viewModel.playUri(item.uri) { ok ->
                                    if (ok) onDismiss() else toast(R.string.search_play_failed)
                                }
                            },
                            onAddToQueue = {
                                viewModel.addToQueue(item.uri) { ok ->
                                    toast(if (ok) R.string.search_added_to_queue else R.string.search_add_failed)
                                }
                            },
                            onRemove = if (mode == SearchMode.MINE && editable) ({ pendingRemoval = item }) else null,
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            modifier = Modifier.reportsUserInteraction(),
            onDismissRequest = { showCreate = false },
            title = { Text(stringResource(R.string.playlists_new)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(MAX_PLAYLIST_NAME_LENGTH)
                        UserInteraction.happened()
                    },
                    label = { Text(stringResource(R.string.playlists_name_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        showCreate = false
                        viewModel.createPlaylist(name) { ok ->
                            if (ok) reload++ else toast(R.string.playlists_create_failed)
                        }
                    },
                ) { Text(stringResource(R.string.playlists_create)) }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    pendingRemoval?.let { item ->
        AlertDialog(
            modifier = Modifier.reportsUserInteraction(),
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.playlists_remove_title)) },
            text = { Text(stringResource(R.string.playlists_remove_message, item.title)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    viewModel.removePlaylist(item.uri) { ok ->
                        if (ok) reload++ else toast(R.string.playlists_remove_failed)
                    }
                }) { Text(stringResource(R.string.playlists_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun BrowseRow(
    item: BrowseItem,
    onPlay: () -> Unit,
    onAddToQueue: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val count = item.itemCount
    MediaRow(
        title = item.title,
        subtitle = if (count != null) pluralStringResource(R.plurals.playlist_item_count, count, count) else item.subtitle,
        imageUrl = item.imageUrl,
        placeholder = item.kind.icon(),
        imageShape = if (item.kind == BrowseKind.ARTIST) CircleShape else RoundedCornerShape(8.dp),
        onClick = onPlay,
        trailing = when {
            onRemove != null -> ({
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.playlists_remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            })
            item.kind == BrowseKind.TRACK -> ({
                IconButton(onClick = onAddToQueue) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = stringResource(R.string.search_add_to_queue))
                }
            })
            else -> null
        },
    )
}

private fun SearchOutcome.toResultsState(): ResultsState = when (this) {
    is SearchOutcome.Results ->
        if (items.isEmpty()) ResultsState.Message(R.string.search_no_results) else ResultsState.Items(items)
    SearchOutcome.Disabled -> ResultsState.Message(R.string.search_disabled, failed = true)
    SearchOutcome.NoSession -> ResultsState.Message(R.string.search_no_session, failed = true)
    is SearchOutcome.RateLimited -> ResultsState.Message(R.string.search_rate_limited, failed = true)
    SearchOutcome.Failed -> ResultsState.Message(R.string.search_failed, failed = true)
}

private fun BrowseKind.icon() = when (this) {
    BrowseKind.TRACK -> Icons.Filled.MusicNote
    BrowseKind.ALBUM -> Icons.Filled.Album
    BrowseKind.ARTIST -> Icons.Filled.Person
    BrowseKind.PLAYLIST -> Icons.Filled.LibraryMusic
}

private fun SearchMode.labelRes(): Int = when (this) {
    SearchMode.TRACKS -> R.string.search_tab_tracks
    SearchMode.ALBUMS -> R.string.search_tab_albums
    SearchMode.ARTISTS -> R.string.search_tab_artists
    SearchMode.PLAYLISTS -> R.string.search_tab_playlists
    SearchMode.MINE -> R.string.search_tab_mine
}

// Matching what the daemon / Spotify accept, so the field can't hold more than will be used.
private const val MAX_QUERY_LENGTH = 200
private const val MAX_PLAYLIST_NAME_LENGTH = 100
