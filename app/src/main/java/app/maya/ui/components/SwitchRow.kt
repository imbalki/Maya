package app.maya.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.maya.ui.theme.MayaColors

/** A card row whose trailing control is an on/off switch; tapping anywhere on the row flips it. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    icon: (@Composable BoxScope.() -> Unit)? = null,
) {
    CardRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        icon = icon,
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null,
        trailing = { MayaSwitch(checked, onCheckedChange, enabled) },
    )
}

/**
 * UX-6 phone-test fix: a row whose name opens a page and whose switch alone turns the thing on or off. Tapping the
 * row runs [onRowClick] (nothing when null) and never flips the switch.
 */
@Composable
fun PageSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onRowClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: (@Composable BoxScope.() -> Unit)? = null,
) {
    CardRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        icon = icon,
        onClick = onRowClick,
        trailing = { MayaSwitch(checked, onCheckedChange, true) },
    )
}

@Composable
private fun MayaSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = MayaColors.Accent,
            checkedThumbColor = MayaColors.Surface,
            uncheckedTrackColor = MayaColors.Border,
            uncheckedThumbColor = MayaColors.Surface,
            uncheckedBorderColor = MayaColors.Border,
        ),
    )
}
