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
        trailing = {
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
        },
    )
}
