package io.github.seky443.librething.ui.dashboard

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.seky443.librething.R
import kotlinx.coroutines.launch

// Less than a whole page, so a row from the last one stays in sight.
private const val PAGE_FRACTION = 0.8f

/**
 * Scrolling [content] as it is -- except in the screensaver, where the system takes swipes for
 * itself: there it gets up and down buttons on its right, since taps still arrive. Each moves
 * [state] by most of [pageHeight] pixels.
 */
@Composable
internal fun ScrollButtonsBox(
    state: ScrollableState,
    pageHeight: () -> Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!LocalInScreensaver.current) {
        Box(modifier) { content() }
        return
    }
    val scope = rememberCoroutineScope()
    fun page(direction: Int) {
        scope.launch { state.animateScrollBy(direction * pageHeight() * PAGE_FRACTION) }
    }
    Row(modifier) {
        Box(Modifier.weight(1f)) { content() }
        Column(
            modifier = Modifier.align(Alignment.CenterVertically).padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FilledTonalIconButton(onClick = { page(-1) }, enabled = state.canScrollBackward, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.content_desc_scroll_up))
            }
            FilledTonalIconButton(onClick = { page(1) }, enabled = state.canScrollForward, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.content_desc_scroll_down))
            }
        }
    }
}

/** A [LazyColumn] with those buttons in the screensaver. */
@Composable
internal fun PagedLazyColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    ScrollButtonsBox(state, pageHeight = { state.layoutInfo.viewportSize.height }, modifier = modifier) {
        LazyColumn(Modifier.fillMaxWidth(), state = state, contentPadding = contentPadding, content = content)
    }
}
