package io.github.seky443.librething.ui.dashboard

import android.app.AlarmManager
import android.content.Context
import android.os.BatteryManager
import android.text.format.DateFormat
import io.github.seky443.librething.data.ClockElementType
import io.github.seky443.librething.data.ClockLayout
import io.github.seky443.librething.service.SpotifyConnectServiceState
import java.util.Date

/** What a clock element without a time pattern currently says; empty when it has nothing to say
 * (no song, no alarm). None of these need a permission. */
internal fun clockWidgetText(context: Context, type: ClockElementType, layout: ClockLayout): String = when (type) {
    ClockElementType.BATTERY -> context.getSystemService(BatteryManager::class.java)?.let { battery ->
        val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (battery.isCharging) "\u26A1 $percent%" else "$percent%"
    }.orEmpty()
    ClockElementType.TRACK -> SpotifyConnectServiceState.nowPlaying.value?.name.orEmpty()
    ClockElementType.ARTIST -> SpotifyConnectServiceState.nowPlaying.value?.artistNames?.joinToString(", ").orEmpty()
    ClockElementType.NEXT_ALARM -> context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.let {
        "\u23F0 " + DateFormat.getTimeFormat(context).format(Date(it.triggerTime))
    }.orEmpty()
    ClockElementType.TEXT -> layout.text
    else -> ""
}
