package de.cubicmeta.mon.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.cubicmeta.mon.AppPage
import de.cubicmeta.mon.Area
import de.cubicmeta.mon.Indicator
import de.cubicmeta.mon.R
import de.cubicmeta.mon.Settings
import de.cubicmeta.mon.sampling.Availability

/** Whether [page] records anything; the overview always counts as active. */
fun pageActive(page: AppPage, settings: Settings, availability: (Indicator) -> Availability): Boolean {
    val area = page.area ?: return true
    return settings.areaActive(area) { availability(it) != Availability.UNSUPPORTED }
}

/** What the banner on top of a page says, or null when there is nothing to say. */
internal sealed interface PageNotice {
    /** The device cannot deliver the page's values at all. */
    data class Unsupported(@param:StringRes val text: Int) : PageNotice

    /** Every indicator of the page is off. */
    data object Inactive : PageNotice

    /** The page's main indicator is off while another of its indicators still records. */
    data class PrimaryOff(@param:StringRes val text: Int) : PageNotice
}

internal fun pageNotice(page: AppPage, settings: Settings, availability: (Indicator) -> Availability): PageNotice? {
    val area = page.area ?: return null
    return when {
        availability(area.primary) == Availability.UNSUPPORTED && !pageActive(page, settings, availability) ->
            PageNotice.Unsupported(area.unsupportedText)
        !pageActive(page, settings, availability) -> PageNotice.Inactive
        !settings.enabledFor(area.primary) -> PageNotice.PrimaryOff(area.offText)
        else -> null
    }
}

@get:StringRes
private val Area.offText: Int
    get() = when (this) {
        Area.BATTERY -> R.string.battery_indicator_off
        Area.CPU -> R.string.cpu_indicator_off
        Area.MEMORY -> R.string.memory_indicator_off
        Area.NETWORK -> R.string.network_indicator_off
        Area.BLUETOOTH -> R.string.bluetooth_indicator_off
    }

@get:StringRes
private val Area.unsupportedText: Int
    get() = when (this) {
        Area.CPU -> R.string.cpu_unsupported
        Area.BLUETOOTH -> R.string.bluetooth_unsupported
        else -> R.string.indicator_unsupported
    }

/**
 * The banner on top of a page whose indicators are (partly) off or unsupported: says so, and
 * offers the way to the settings where they are switched on again.
 */
@Composable
fun InactiveBanner(page: AppPage, settings: Settings, availability: (Indicator) -> Availability, onOpenSettings: () -> Unit) {
    val notice = pageNotice(page, settings, availability) ?: return
    val text = when (notice) {
        is PageNotice.Unsupported -> stringResource(notice.text)
        PageNotice.Inactive -> stringResource(R.string.page_inactive, stringResource(page.label))
        is PageNotice.PrimaryOff -> stringResource(notice.text)
    }
    Card(
        Modifier.fillMaxWidth(),
        // A muted surface, not an accent colour: "off" is a neutral state, not a highlight.
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = if (notice is PageNotice.Unsupported) 16.dp else 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(painterResource(R.drawable.ic_info), contentDescription = null, modifier = Modifier.padding(top = 2.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp, end = 8.dp))
            }
            if (notice !is PageNotice.Unsupported) {
                TextButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.open_settings))
                }
            }
        }
    }
}
