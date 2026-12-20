package app.maya.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes

/** The 44dp rounded square that holds a row's icon (or a short letter/glyph). */
@Composable
fun IconTile(
    modifier: Modifier = Modifier,
    tint: Color = MayaColors.Accent.copy(alpha = 0.10f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.size(44.dp).clip(MayaShapes.Tile).background(tint),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * A card with an icon tile, a title, an optional line under it and an optional trailing slot (a switch, a badge,
 * a chevron). Tappable when [onClick] is given.
 */
@Composable
fun CardRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    icon: (@Composable BoxScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val shape = MayaShapes.Card
    var m = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(MayaColors.Surface)
        .border(1.dp, MayaColors.Border, shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(
        modifier = m.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) IconTile(content = icon)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MayaColors.Ink)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            }
        }
        if (trailing != null) trailing()
    }
}
