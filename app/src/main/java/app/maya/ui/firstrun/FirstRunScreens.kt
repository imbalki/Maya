package app.maya.ui.firstrun

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maya.ui.components.Glyph
import app.maya.ui.components.GlyphIcon
import app.maya.ui.components.IconTile
import app.maya.ui.components.MayaTints
import app.maya.ui.components.PrimaryButton
import app.maya.ui.components.ProgressDots
import app.maya.ui.home.Suggestion
import app.maya.ui.home.SuggestionCard
import app.maya.ui.home.Suggestions
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme

/** UX-1: the four screens of the first run; the words and layout follow the mockup (Welcome ... FirstTask). */
@Composable
fun FirstRunFlow(
    state: FirstRunState,
    connected: Boolean,
    notice: String?,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onUsedBefore: () -> Unit,
    onPick: (BrainChoice) -> Unit,
    onSignIn: () -> Unit,
    onHaveKey: () -> Unit,
    onTry: (Suggestion) -> Unit,
    onDone: () -> Unit,
) {
    when (state.step) {
        FirstRunStep.WELCOME -> TourPage(
            state, showBack = false, onBack = onBack,
            primary = "Get started", onPrimary = onNext,
            secondary = "I've used Maya before", onSecondary = onUsedBefore,
        ) { WelcomeBody() }
        FirstRunStep.HOW_IT_WORKS -> TourPage(
            state, showBack = false, onBack = onBack,
            primary = "Next", onPrimary = onNext,
            secondary = "Back", onSecondary = onBack,
        ) { HowItWorksBody() }
        FirstRunStep.CONNECT_BRAIN -> TourPage(
            state, showBack = true, onBack = onBack,
            primary = if (connected) "Continue" else state.choice.signInLabel,
            onPrimary = if (connected) onNext else onSignIn,
            secondary = "I have a key", onSecondary = onHaveKey,
        ) { ConnectBrainBody(state.choice, connected, notice, onPick) }
        FirstRunStep.FIRST_TASK -> TourPage(
            state, showBack = false, onBack = onBack,
            primary = "Go to Maya", onPrimary = onDone,
            footnote = "You can replay this tour anytime in Settings.",
        ) { FirstTaskBody(onTry) }
    }
}

/** The frame every tour screen shares: progress dots on top, the body, the main button and a quiet second one. */
@Composable
private fun TourPage(
    state: FirstRunState,
    showBack: Boolean,
    onBack: () -> Unit,
    primary: String,
    onPrimary: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
    footnote: String? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MayaColors.Ground)
            .safeDrawingPadding(),
    ) {
        Box(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp).heightIn(min = 44.dp)) {
            if (showBack) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MayaColors.Surface)
                        .border(1.dp, MayaColors.Border, CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = "Back" }
                        .align(Alignment.CenterStart),
                    contentAlignment = Alignment.Center,
                ) { GlyphIcon(Glyph.BACK, MayaColors.Ink) }
            }
            ProgressDots(count = state.count, current = state.index, modifier = Modifier.align(Alignment.Center))
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 24.dp),
            content = body,
        )
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PrimaryButton(text = primary, onClick = onPrimary)
            if (secondary != null) {
                TextButton(onClick = onSecondary, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(secondary, color = MayaColors.Accent, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (footnote != null) {
                Text(footnote, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet, textAlign = TextAlign.Center)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- 1. Welcome

@Composable
private fun ColumnScope.WelcomeBody() {
    WelcomePicture(Modifier.align(Alignment.CenterHorizontally))
    Spacer(Modifier.height(28.dp))
    Text(
        "Meet Maya",
        style = MaterialTheme.typography.headlineMedium,
        color = MayaColors.Ink,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    Text(
        "Tell Maya what you need. It does it on your phone.",
        style = MaterialTheme.typography.bodyLarge,
        color = MayaColors.Quiet,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** A phone with Maya on it, and three things it can do floating around it (a cab, a message, an alarm). */
@Composable
private fun WelcomePicture(modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(280.dp)
            .semantics { contentDescription = "Picture: Maya on a phone, with a cab, a message and an alarm around it." },
    ) {
        val w = maxWidth.value
        val cx = w / 2
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            val x = { v: Float -> (cx + v) * d }
            val y = { v: Float -> v * d }
            drawCircle(MayaTints.AccentSoft, 124 * d, Offset(x(0f), y(140f)))
            val dash = PathEffect.dashPathEffect(floatArrayOf(1 * d, 8 * d))
            drawLine(MayaTints.Dash, Offset(x(-77f), y(92f)), Offset(x(-50f), y(104f)), 3 * d, StrokeCap.Round, dash)
            drawLine(MayaTints.Dash, Offset(x(85f), y(118f)), Offset(x(50f), y(126f)), 3 * d, StrokeCap.Round, dash)
            drawLine(MayaTints.Dash, Offset(x(-65f), y(210f)), Offset(x(-50f), y(196f)), 3 * d, StrokeCap.Round, dash)
            // the phone
            drawRoundRect(MayaColors.Surface, Offset(x(-50f), y(32f)), Size(100 * d, 200 * d), CornerRadius(18 * d))
            drawRoundRect(MayaColors.Ink, Offset(x(-50f), y(32f)), Size(100 * d, 200 * d), CornerRadius(18 * d), style = Stroke(3 * d))
            drawRoundRect(MayaTints.Line, Offset(x(-15f), y(44f)), Size(30 * d, 5 * d), CornerRadius(2.5f * d))
            drawCircle(MayaColors.Accent, 26 * d, Offset(x(0f), y(96f)))
            drawRoundRect(MayaTints.AccentSoft, Offset(x(-34f), y(144f)), Size(68 * d, 10 * d), CornerRadius(5 * d))
            drawRoundRect(MayaTints.TealSoft, Offset(x(-34f), y(162f)), Size(48 * d, 10 * d), CornerRadius(5 * d))
            drawRoundRect(MayaTints.AmberSoft, Offset(x(-34f), y(180f)), Size(58 * d, 10 * d), CornerRadius(5 * d))
            drawRoundRect(MayaTints.Line, Offset(x(-15f), y(216f)), Size(30 * d, 4 * d), CornerRadius(2 * d))
            drawCircle(Color(0xFFC9C4F0), 5 * d, Offset(x(91f), y(208f)))
            drawCircle(Color(0xFFC9C4F0), 4 * d, Offset(x(109f), y(52f)))
            drawCircle(Color(0xFFC9C4F0), 3 * d, Offset(x(-125f), y(152f)))
        }
        Text(
            "M",
            color = MayaColors.Surface,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(52.dp).offset(x = (cx - 26).dp, y = 80.dp),
        )
        FloatingThing(Glyph.CAR, MayaColors.Accent, (cx - 107).dp, 52.dp)
        FloatingThing(Glyph.CHAT, MayaColors.Teal, (cx + 85).dp, 84.dp)
        FloatingThing(Glyph.CLOCK, MayaTints.AmberLine, (cx - 121).dp, 194.dp)
    }
}

@Composable
private fun FloatingThing(glyph: Glyph, tint: Color, x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .offset(x = x, y = y)
            .size(60.dp)
            .clip(CircleShape)
            .background(MayaColors.Surface)
            .border(1.5.dp, MayaColors.Border, CircleShape),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, tint, size = 24.dp) }
}

// ---------------------------------------------------------------------------------------------- 2. How it works

@Composable
private fun ColumnScope.HowItWorksBody() {
    Text("How it works", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
    Spacer(Modifier.height(36.dp))
    HowStep(1, "You ask", "Type or say what you need", Glyph.MIC, MayaTints.AccentSoft, MayaColors.Accent)
    DashedLink()
    HowStep(2, "Maya does it", "It opens apps and taps for you", Glyph.HAND, MayaTints.TealSoft, MayaColors.Teal)
    DashedLink()
    HowStep(3, "You stay in charge", "It asks before sending, paying or deleting", Glyph.SHIELD, MayaTints.AmberSoft, MayaTints.AmberLine)
}

@Composable
private fun HowStep(n: Int, title: String, line: String, glyph: Glyph, tileBg: Color, tileLine: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(MayaColors.Accent), contentAlignment = Alignment.Center) {
            Text("$n", color = MayaColors.Surface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
        }
        IconTile(tint = tileBg) { GlyphIcon(glyph, tileLine) }
    }
}

@Composable
private fun DashedLink() {
    Canvas(Modifier.padding(start = 23.dp).width(2.dp).height(44.dp)) {
        drawLine(
            MayaTints.Dash, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2 * density,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * density, 4 * density)),
        )
    }
}

// ---------------------------------------------------------------------------------------------- 3. Connect Maya's brain

@Composable
private fun ColumnScope.ConnectBrainBody(choice: BrainChoice, connected: Boolean, notice: String?, onPick: (BrainChoice) -> Unit) {
    Text("Connect Maya's brain", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
    Spacer(Modifier.height(8.dp))
    Text("Maya needs an AI service to think. Pick one.", style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
    Spacer(Modifier.height(24.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BrainOption(BrainChoice.OPENROUTER, choice == BrainChoice.OPENROUTER, Glyph.NETWORK, MayaTints.AccentSoft, MayaColors.Accent,
            MayaTints.TealSoft, MayaColors.Teal, onPick)
        BrainOption(BrainChoice.OPENCODE_GO, choice == BrainChoice.OPENCODE_GO, Glyph.CODE, MayaTints.TealSoft, MayaColors.Teal,
            MayaTints.AmberSoft, MayaColors.AmberText, onPick)
    }
    Spacer(Modifier.height(24.dp))
    if (connected) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MayaShapes.Card)
                .background(MayaTints.TealSoft)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlyphIcon(Glyph.CHECK, MayaColors.Teal)
            Text("${choice.title} is connected.", style = MaterialTheme.typography.bodyMedium, color = MayaColors.Ink)
        }
    } else {
        WhatHappensNext()
    }
    if (notice != null) {
        Spacer(Modifier.height(12.dp))
        Text(
            notice,
            style = MaterialTheme.typography.bodyMedium,
            color = MayaColors.AmberText,
            modifier = Modifier.fillMaxWidth().clip(MayaShapes.Card).background(MayaColors.AmberBg).padding(14.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrainOption(
    c: BrainChoice,
    selected: Boolean,
    glyph: Glyph,
    tileBg: Color,
    tileLine: Color,
    tagBg: Color,
    tagText: Color,
    onPick: (BrainChoice) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 88.dp)
            .clip(MayaShapes.Card)
            .background(MayaColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) MayaColors.Accent else MayaColors.Border, MayaShapes.Card)
            .selectable(selected = selected, role = Role.RadioButton) { onPick(c) }
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconTile(tint = tileBg) { GlyphIcon(glyph, tileLine) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // UX-2 phone-test fix: on a narrow phone the tag ("Free to start", "$10 a month") moves under the title
            // instead of being squeezed to one letter per line; it never wraps or shrinks below its text.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(c.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink)
                Tag(c.tag, tagBg, tagText)
            }
            Text(c.line, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
        }
        Box(
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .border(2.dp, if (selected) MayaColors.Accent else MayaTints.DotOff, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(MayaColors.Accent))
        }
    }
}

/** A small coloured label. One line, never wrapped: a FlowRow around it moves it to the next line instead. */
@Composable
private fun Tag(text: String, bg: Color, fg: Color) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(11.dp)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** UX-2: the picture of what happens after Sign in: tap, sign in on the service's page, come back. */
@Composable
private fun WhatHappensNext() {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MayaShapes.Card)
            .background(MayaColors.Surface)
            .border(1.dp, MayaColors.Border, MayaShapes.Card)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("What happens next", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Quiet)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
            // equal shares, not fixed widths: three steps and two arrows fit a 360dp-wide phone (phone test)
            NextStep(Glyph.PHONE, MayaTints.AccentSoft, MayaColors.Accent, "Tap Sign in", Modifier.weight(1f))
            Box(Modifier.padding(top = 10.dp)) { GlyphIcon(Glyph.ARROW, MayaTints.Hint, size = 20.dp) }
            NextStep(Glyph.BROWSER, MayaTints.AccentSoft, MayaColors.Accent, "Sign in or create account", Modifier.weight(1f))
            Box(Modifier.padding(top = 10.dp)) { GlyphIcon(Glyph.ARROW, MayaTints.Hint, size = 20.dp) }
            NextStep(Glyph.CHECK, MayaTints.TealSoft, MayaColors.Teal, "Come back here", Modifier.weight(1f))
        }
    }
}

@Composable
private fun NextStep(glyph: Glyph, bg: Color, line: Color, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, line, size = 20.dp)
        }
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = MayaColors.Ink, textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------------------------------------- 4. First task

@Composable
private fun ColumnScope.FirstTaskBody(onTry: (Suggestion) -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(MayaTints.TealSoft), contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.CHECK, MayaColors.Teal, size = 32.dp)
        }
        Text("You're all set", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink, textAlign = TextAlign.Center)
        Text("Try one of these to see Maya work.", style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(28.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (s in Suggestions.firstTask) SuggestionCard(s) { onTry(s) }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun ConnectBrainPreview() {
    MayaTheme {
        FirstRunFlow(FirstRunState(step = FirstRunStep.CONNECT_BRAIN), false, null, {}, {}, {}, {}, {}, {}, {}, {})
    }
}
