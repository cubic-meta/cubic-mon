package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.R
import de.cubicmeta.mon.history.SeriesId
import kotlinx.coroutines.launch

/**
 * What a series measures and how to read its values, for those that are not self-explanatory;
 * null where the label and unit say it all. Exhaustive on purpose, so that every new series
 * needs a decision.
 */
@get:StringRes
val SeriesId.info: Int?
    get() = when (this) {
        SeriesId.BATTERY_LEVEL, SeriesId.BATTERY_TEMP_DECI_C, SeriesId.BATTERY_VOLTAGE_MV, SeriesId.STORAGE_FREE_KB -> null
        SeriesId.BATTERY_CURRENT_UA -> R.string.info_battery_current
        SeriesId.BATTERY_CHARGING -> R.string.info_battery_charging
        SeriesId.SCREEN_ON -> R.string.info_screen_on
        SeriesId.CPU_FREQ_PERMILLE -> R.string.info_cpu_frequency
        SeriesId.CPU_CLUSTER_0_KHZ, SeriesId.CPU_CLUSTER_1_KHZ, SeriesId.CPU_CLUSTER_2_KHZ, SeriesId.CPU_CLUSTER_3_KHZ ->
            R.string.info_cpu_clusters
        SeriesId.THERMAL_STATUS -> R.string.info_thermal_status
        SeriesId.THERMAL_HEADROOM_PERMILLE -> R.string.info_thermal_headroom
        SeriesId.SWAP_USED_KB -> R.string.info_swap
        SeriesId.LOW_MEMORY -> R.string.info_low_memory
        SeriesId.WIFI_RSSI_DBM, SeriesId.MOBILE_DBM -> R.string.info_signal_dbm
        SeriesId.WIFI_LINK_MBPS -> R.string.info_link_speed
        SeriesId.MOBILE_LEVEL -> R.string.info_mobile_level
        SeriesId.LATENCY_MS -> R.string.info_latency
        SeriesId.LOSS_PERMILLE -> R.string.info_loss
        SeriesId.BLUETOOTH_ON -> R.string.info_bluetooth_on
        SeriesId.BLUETOOTH_CONNECTED -> R.string.info_bluetooth_connected
    }

/** [text] followed by an info button when there is an explanation, titled [infoTitle]; the same everywhere a label can carry one. */
@Composable
fun LabelWithInfo(
    text: String,
    @StringRes info: Int?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    infoTitle: String = text,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = style, color = color, modifier = Modifier.weight(1f, fill = false))
        if (info != null) InfoTooltip(info, infoTitle)
    }
}

/** Labels that sit next to labels with an info button take this minimum height, so their rows stay aligned. */
val INFO_BUTTON_SIZE = 24.dp

/** A small info icon; tapping it shows [text] in a rich tooltip titled [title] until the user taps elsewhere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoTooltip(@StringRes text: Int, title: String) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            RichTooltip(title = { Text(title) }) { Text(stringResource(text)) }
        },
        state = state,
    ) {
        Box(
            Modifier
                .size(INFO_BUTTON_SIZE)
                .clip(CircleShape)
                .clickable { scope.launch { state.show() } },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_info),
                contentDescription = stringResource(R.string.info_about, title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
