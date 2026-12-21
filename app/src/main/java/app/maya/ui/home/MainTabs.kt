package app.maya.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maya.ui.components.Glyph
import app.maya.ui.components.GlyphIcon
import app.maya.ui.components.MayaTints
import app.maya.ui.theme.MayaColors

/** UX-5: the only three tabs. */
enum class MainTab(val label: String, val glyph: Glyph) {
    HOME("Home", Glyph.HOME),
    TASKS("Tasks", Glyph.TASKS),
    SETTINGS("Settings", Glyph.SETTINGS),
}

@Composable
fun MainTabBar(selected: MainTab, onSelect: (MainTab) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(MayaColors.Surface)) {
        HorizontalDivider(color = MayaColors.Border)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            for (tab in MainTab.entries) {
                val on = tab == selected
                Column(
                    Modifier
                        .weight(1f)
                        .height(60.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Tab) { onSelect(tab) }
                        .semantics { this.selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) MayaTints.AccentSoft else MayaColors.Surface)
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                    ) { GlyphIcon(tab.glyph, if (on) MayaColors.Accent else MayaColors.Quiet, size = 22.dp) }
                    Text(
                        tab.label,
                        fontSize = 12.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) MayaColors.Ink else MayaColors.Quiet,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
