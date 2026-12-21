package app.maya.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes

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
 * row's name runs [onRowClick] (nothing when null) and never flips the switch.
 *
 * UX-6 phone test 4: the switch only flipped when tapped dead centre (its edges opened the page). The switch now
 * sits in a touch area of its own, the row's full height and at least 48 dp wide (Material's minimum), from the
 * text's end to the card's edge; the name's area opens the page.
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
    val shape = MayaShapes.Card
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(MayaColors.Surface)
            .border(1.dp, MayaColors.Border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var name = Modifier.weight(1f).fillMaxHeight()
        if (onRowClick != null) name = name.clickable(onClick = onRowClick)
        Row(
            modifier = name.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) IconTile(content = icon)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MayaColors.Ink)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(start = 8.dp, end = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            // (no handler of its own: a tap anywhere in this area flips it, through the toggleable above)
            MayaSwitch(checked, null, true)
        }
    }
}

@Composable
private fun MayaSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, enabled: Boolean) {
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
