package app.maya.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maya.ui.components.IconTile
import app.maya.ui.components.Glyph
import app.maya.ui.components.GlyphIcon
import app.maya.ui.components.MayaTints
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme

/** Tile background and line colour for a suggestion's tone. */
fun TileTone.colors(): Pair<Color, Color> = when (this) {
    TileTone.ACCENT -> MayaTints.AccentSoft to MayaColors.Accent
    TileTone.TEAL -> MayaTints.TealSoft to MayaColors.Teal
    TileTone.AMBER -> MayaTints.AmberSoft to MayaTints.AmberLine
}

/** A suggestion as a card: its tile and its words. Tapping it is the caller's (Home: fills the message box, UX-5). */
@Composable
fun SuggestionCard(s: Suggestion, onClick: () -> Unit) {
    val (bg, line) = s.tone.colors()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(MayaShapes.Card)
            .background(MayaColors.Surface)
            .border(1.dp, MayaColors.Border, MayaShapes.Card)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconTile(tint = bg) { GlyphIcon(s.glyph, line) }
        Text(s.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = MayaColors.Ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    text: String,
    onTextChange: (String) -> Unit,
    running: Int,
    onSuggestion: (Suggestion) -> Unit,
    onSend: () -> Unit,
    onMic: () -> Unit,
    onHelp: () -> Unit,
    onRunning: () -> Unit,
    onTab: (MainTab) -> Unit,
    /** MA-1: how many mini apps Maya made (a row opens My mini apps when there is one). */
    miniApps: Int = 0,
    onMiniApps: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MayaColors.Ground)
            .safeDrawingPadding(),
    ) {
        // header: Maya, and help (UX-7: replays the tour)
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(MayaColors.Accent), contentAlignment = Alignment.Center) {
                Text("M", color = MayaColors.Surface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "Maya",
                style = MaterialTheme.typography.titleLarge,
                color = MayaColors.Ink,
                modifier = Modifier.padding(start = 10.dp).weight(1f),
            )
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MayaColors.Surface)
                    .border(1.dp, MayaColors.Border, CircleShape)
                    .clickable(role = Role.Button, onClick = onHelp)
                    .semantics { contentDescription = "Help: how Maya works" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.HELP, MayaColors.Ink) }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "What can I do for you?",
                style = MaterialTheme.typography.headlineMedium,
                color = MayaColors.Ink,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            // UX-5, phone test 10: a tap only fills the box below. While the keyboard is up the suggestions step aside, so
            // none slides into the place where the box sits when the keyboard goes down (a mis-tap there started tasks)
            if (!WindowInsets.isImeVisible) for (s in Suggestions.home) SuggestionCard(s) { onSuggestion(s) }
            if (miniApps > 0 && !WindowInsets.isImeVisible) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MayaShapes.Card)
                        .background(MayaTints.AmberSoft)
                        .clickable(role = Role.Button, onClick = onMiniApps)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (miniApps == 1) "My mini apps · 1" else "My mini apps · $miniApps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MayaColors.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text("Open", style = MaterialTheme.typography.titleMedium, color = MayaColors.Accent, maxLines = 1, softWrap = false)
                }
            }
            if (running > 0) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MayaShapes.Card)
                        .background(MayaTints.TealSoft)
                        .clickable(onClick = onRunning)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(MayaColors.Teal))
                    Text(
                        if (running == 1) "1 task running in the background" else "$running tasks running in the background",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MayaColors.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text("See", style = MaterialTheme.typography.titleMedium, color = MayaColors.Teal, maxLines = 1, softWrap = false)
                }
            }
        }

        // the big mic and the one text box
        Column(
            Modifier.fillMaxWidth().imePadding().padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(72.dp)
                    .shadow(8.dp, CircleShape)
                    .clip(CircleShape)
                    .background(MayaColors.Accent)
                    .clickable(role = Role.Button, onClick = onMic)
                    .semantics { contentDescription = "Talk to Maya" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.MIC, MayaColors.Surface, size = 30.dp) }
            Text("Tap to talk, or type below", style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = { Text("Ask Maya anything", color = MayaTints.Hint) },
                    singleLine = true,
                    shape = MayaShapes.Pill,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MayaColors.Surface,
                        unfocusedContainerColor = MayaColors.Surface,
                        focusedBorderColor = MayaColors.Accent,
                        unfocusedBorderColor = MayaColors.Border,
                    ),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Message Maya" },
                )
                if (text.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(MayaColors.Accent)
                            .clickable(role = Role.Button, onClick = onSend)
                            .semantics { contentDescription = "Send" },
                        contentAlignment = Alignment.Center,
                    ) { GlyphIcon(Glyph.ARROW, MayaColors.Surface) }
                }
            }
        }
        MainTabBar(selected = MainTab.HOME, onSelect = onTab)
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun HomePreview() {
    MayaTheme {
        HomeScreen("", {}, 1, {}, {}, {}, {}, {}, {})
    }
}
