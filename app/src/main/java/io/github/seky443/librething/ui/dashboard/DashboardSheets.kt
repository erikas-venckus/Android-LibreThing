package io.github.seky443.librething.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.seky443.librething.R
import io.github.seky443.librething.data.PanelSection
import kotlinx.coroutines.launch

/** What's open over the simple dashboard. */
internal sealed interface DashboardSheet {
    /** The long-press menu, used while nothing is merged. */
    data object Menu : DashboardSheet
    data object Search : DashboardSheet
    data object Queue : DashboardSheet
    data object Devices : DashboardSheet

    /** Several [sections] (never empty) as tabs of one sheet. */
    data class Panel(val sections: List<PanelSection>) : DashboardSheet
}

/** What a dashboard button does, offered in the long-press sheets while that button isn't on
 * screen. */
internal data class SheetAction(val icon: ImageVector, @param:StringRes val labelRes: Int, val run: () -> Unit)

@Composable
internal fun DashboardSheetHost(
    sheet: DashboardSheet,
    viewModel: DashboardViewModel,
    hiddenActions: List<SheetAction>,
    onShow: (DashboardSheet) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val openSettings = {
        onDismiss()
        onOpenSettings()
    }
    // The sheet closes first: these act on the dashboard underneath.
    val actions = hiddenActions.map { action ->
        action.copy(run = {
            onDismiss()
            action.run()
        })
    }
    val inScreensaver = LocalScreensaverHost.current != null
    val shown = when {
        !inScreensaver -> sheet
        sheet == DashboardSheet.Search -> DashboardSheet.Panel(listOf(PanelSection.PLAYLISTS))
        sheet is DashboardSheet.Panel -> DashboardSheet.Panel(screensaverSections(sheet.sections))
        else -> sheet
    }
    when (shown) {
        DashboardSheet.Menu -> MenuSheet(actions, panels = viewModel.panelsAvailable, onShow = onShow, onOpenSettings = openSettings, onDismiss = onDismiss)
        DashboardSheet.Search -> SearchSheet(viewModel = viewModel, onDismiss = onDismiss)
        DashboardSheet.Queue -> QueueSheet(viewModel = viewModel, onDismiss = onDismiss)
        DashboardSheet.Devices -> DevicesSheet(viewModel = viewModel, onDismiss = onDismiss)
        is DashboardSheet.Panel ->
            PanelSheet(shown.sections, viewModel, actions, onOpenSettings = openSettings, onDismiss = onDismiss)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuSheet(
    actions: List<SheetAction>,
    panels: Boolean,
    onShow: (DashboardSheet) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppSheet(onDismiss) {
        // Scrolls: with hidden buttons added, the menu can outgrow a landscape screen.
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (panels) {
                MenuRow(Icons.Filled.Search, R.string.search_title) { onShow(DashboardSheet.Search) }
                MenuRow(Icons.AutoMirrored.Filled.QueueMusic, R.string.menu_queue_and_playlists) {
                    onShow(DashboardSheet.Panel(listOf(PanelSection.QUEUE, PanelSection.PLAYLISTS)))
                }
                MenuRow(Icons.Filled.Devices, R.string.devices_title) { onShow(DashboardSheet.Devices) }
            }
            actions.forEach { MenuRow(it.icon, it.labelRes, it.run) }
            MenuRow(Icons.Filled.Settings, R.string.nav_destination_settings, onClick = onOpenSettings)
        }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, @StringRes labelRes: Int, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(stringResource(labelRes)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PanelSheet(
    sections: List<PanelSection>,
    viewModel: DashboardViewModel,
    actions: List<SheetAction>,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Starts over on the first tab when the set of tabs changes.
    val pager = key(sections) { rememberPagerState { sections.size } }
    val scope = rememberCoroutineScope()
    ListSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            SecondaryTabRow(
                selectedTabIndex = pager.currentPage.coerceAtMost(sections.lastIndex),
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                divider = {},
            ) {
                sections.forEachIndexed { index, section ->
                    Tab(
                        selected = index == pager.currentPage,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        text = { Text(stringResource(section.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.content_desc_settings))
            }
        }
        if (actions.isNotEmpty()) {
            // At least as wide as the sheet, so the buttons spread out evenly; they scroll once
            // they need more than that.
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                actions.forEach { action ->
                    AssistChip(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        onClick = action.run,
                        label = { Text(stringResource(action.labelRes)) },
                        leadingIcon = {
                            Icon(action.icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
                        },
                    )
                }
            }
        }
        // Swiping sideways moves between the tabs too.
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.Top,
            key = { sections[it] },
        ) { page ->
            // Fills the page, so a swipe beside a short list counts as well.
            Column(Modifier.fillMaxSize()) {
                when (sections[page]) {
                    // "My playlists" stays inside search unless this panel gives it a tab of its own.
                    PanelSection.SEARCH -> SearchPanel(
                        viewModel,
                        catalog = true,
                        library = PanelSection.PLAYLISTS !in sections,
                        onDismiss = onDismiss,
                    )
                    PanelSection.QUEUE -> QueuePanel(viewModel, onDismiss = onDismiss)
                    PanelSection.PLAYLISTS -> SearchPanel(viewModel, catalog = false, library = true, onDismiss = onDismiss)
                    PanelSection.DEVICES -> DevicesPanel(viewModel, onDismiss = onDismiss)
                }
            }
        }
    }
}
