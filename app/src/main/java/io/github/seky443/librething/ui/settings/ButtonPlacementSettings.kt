package io.github.seky443.librething.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.seky443.librething.R
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.ButtonPlacement
import io.github.seky443.librething.data.PanelSection

private val SegmentWidth = 84.dp

/** One choice per main screen button of where its function lives; [panels] leaves out search, the
 * queue, devices and playlists when the playback engine has none. */
@Composable
internal fun ButtonPlacementSettings(prefs: AppPreferences, panels: Boolean, update: ((AppPreferences) -> AppPreferences) -> Unit) {
    if (panels) Text(
        stringResource(R.string.settings_buttons_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )

    @Composable
    fun sectionRow(section: PanelSection, options: List<ButtonPlacement>) {
        ChoiceRow(
            label = section.labelRes,
            options = options,
            selected = prefs.placementOf(section),
            optionLabel = {
                // Playlists has no button of its own: "shown" means it stays within search.
                if (section == PanelSection.PLAYLISTS && it == ButtonPlacement.SHOWN) R.string.placement_in_search else it.labelRes
            },
            onSelected = { placement -> update { it.withPlacement(section, placement) } },
        )
    }
    if (panels) {
        sectionRow(PanelSection.SEARCH, ButtonPlacement.entries)
        sectionRow(PanelSection.QUEUE, ButtonPlacement.entries)
        sectionRow(PanelSection.DEVICES, ButtonPlacement.entries)
    }

    val shownOrHidden = listOf(ButtonPlacement.SHOWN, ButtonPlacement.HIDDEN)
    fun placement(hidden: Boolean) = if (hidden) ButtonPlacement.HIDDEN else ButtonPlacement.SHOWN
    ChoiceRow(
        label = R.string.button_console,
        options = shownOrHidden,
        selected = placement(prefs.hideConsoleButtonEnabled),
        optionLabel = { it.labelRes },
        onSelected = { choice -> update { it.copy(hideConsoleButtonEnabled = choice == ButtonPlacement.HIDDEN) } },
    )
    ChoiceRow(
        label = R.string.button_fake_sleep,
        options = shownOrHidden,
        selected = placement(prefs.hideFakeSleepButtonEnabled),
        optionLabel = { it.labelRes },
        onSelected = { choice -> update { it.copy(hideFakeSleepButtonEnabled = choice == ButtonPlacement.HIDDEN) } },
    )

    ChoiceRow(
        label = R.string.button_disconnect,
        options = shownOrHidden,
        selected = placement(prefs.hideDisconnectButtonEnabled),
        optionLabel = { it.labelRes },
        onSelected = { choice -> update { it.copy(hideDisconnectButtonEnabled = choice == ButtonPlacement.HIDDEN) } },
    )

    if (panels) sectionRow(PanelSection.PLAYLISTS, listOf(ButtonPlacement.SHOWN, ButtonPlacement.PANEL))
}

@Composable
private fun ChoiceRow(
    @StringRes label: Int,
    options: List<ButtonPlacement>,
    selected: ButtonPlacement,
    optionLabel: (ButtonPlacement) -> Int,
    onSelected: (ButtonPlacement) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow(Modifier.width(SegmentWidth * options.size)) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        onSelected(option)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    // No check mark: the fill already marks the choice, and the label needs the room.
                    icon = {},
                ) { Text(stringResource(optionLabel(option)), maxLines = 1) }
            }
        }
    }
}
