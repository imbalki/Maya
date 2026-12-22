package app.maya.ui.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maya.LegacyBridge
import app.maya.run.WorkMode
import app.maya.lite.QuickSettings
import app.maya.ui.components.Glyph
import app.maya.ui.components.GlyphIcon
import app.maya.ui.components.IconTile
import app.maya.ui.components.MayaTints
import app.maya.ui.components.PageSwitchRow
import app.maya.ui.firstrun.FirstRunActivity
import app.maya.ui.home.HomeActivity
import app.maya.ui.home.MainTab
import app.maya.ui.home.MainTabBar
import app.maya.ui.models.ModelsActivity
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme

/**
 * UX-6: Settings. Maya's brain, Voice and Show me how (UX-7) up top; the extra features below, each off on a fresh
 * install. Turning one on opens its setup screen where one exists already. Everything else is under More settings.
 */
class MayaSettingsActivity : ComponentActivity() {
    private lateinit var features: Features
    private val on = mutableStateMapOf<ExtraFeature, Boolean>()
    private var brain by mutableStateOf("")
    private var quick by mutableStateOf("")
    private var work by mutableStateOf("")
    private var fewerChecks by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        features = Features.of(this)
        setContent {
            MayaTheme {
                SettingsScreen(
                    brainStatus = brain,
                    voiceStatus = "How Maya listens and speaks",
                    isOn = { on[it] ?: false },
                    onBrain = { LegacyBridge.openBrainSettings(this) },
                    quickStatus = quick,
                    onQuick = ::editQuick,
                    workStatus = work,
                    onWork = ::editWork,
                    onVoice = { LegacyBridge.openOldSettings(this, "voice") },
                    onShowMeHow = { startActivity(FirstRunActivity.replay(this)) },
                    onToggle = ::toggle,
                    onSetUp = ::setUp,
                    onMore = { LegacyBridge.openOldSettings(this, null) },
                    onAbout = { LegacyBridge.openOldSettings(this, "about") },
                    onTab = ::tab,
                    backgroundOffered = WorkMode.showBackgroundOption(android.os.Build.VERSION.SDK_INT),
                    fewerChecks = fewerChecks,
                    onFewerChecks = { v ->
                        app.maya.approvals.SafetyMode.save(this, v)
                        fewerChecks = v
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        for (f in ExtraFeature.entries) on[f] = features.isOn(f)
        brain = SettingsRules.brainStatus(LegacyBridge.openRouterConnected(), LegacyBridge.openCodeGoConnected())
        quick = QuickSettings.summary(QuickSettings.on(this), QuickSettings.model(this)) +
            if (QuickSettings.on(this)) " · " + QuickSettings.plannerSummary(QuickSettings.planner(this)) else ""
        work = workSummary()
        app.maya.approvals.SafetyMode.load(this)
        fewerChecks = app.maya.approvals.SafetyMode.fewerChecks()
    }

    /** UX-4: the line under "How Maya works" (new chats' default; each chat has its chip on the message box). */
    private fun workSummary(): String {
        val bg = LegacyBridge.workInBackground(this)
        return WorkMode.describeFor(bg, LegacyBridge.backgroundReady(this), android.os.Build.VERSION.SDK_INT)
    }

    /**
     * UX-4, PC-2, PC-4: new chats' default: Watch (Maya works on the screen, step by step) or Background (Maya's hidden
     * screen while the phone is in use). Each chat changes it with the chip on its message box.
     */
    private fun editWork() {
        // PC-2, UX-4: on Android 11 and 12 there is no choice to make: Watch, and the one line why
        if (!WorkMode.showBackgroundOption(android.os.Build.VERSION.SDK_INT)) {
            LegacyBridge.setWorkInBackground(this, false)
            android.app.AlertDialog.Builder(this)
                .setTitle("How Maya works on your phone")
                .setMessage(WorkMode.OLD_PHONE)
                .setPositiveButton("OK", null)
                .show()
            work = workSummary()
            return
        }
        val bg = LegacyBridge.workInBackground(this)
        val ready = LegacyBridge.backgroundReady(this)
        val items = arrayOf(
            "Watch: see each step on your screen",
            "Background: work on a hidden screen" + if (ready) "" else " (set up Background mode first)",
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("How Maya works on your phone")
            .setSingleChoiceItems(items, if (bg) 1 else 0) { d, which ->
                LegacyBridge.setWorkInBackground(this, which == 1)
                work = workSummary()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * AG-1: the quick helper's setting: on or off, and its model (an OpenRouter model id, or "@service/model" for
     * another service; empty: the model picked for the chat, PR-1).
     */
    private fun editQuick() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val on = android.widget.CheckBox(this).apply {
            text = "Use the quick helper for phone tasks"
            isChecked = QuickSettings.on(this@MayaSettingsActivity)
        }
        val info = android.widget.TextView(this).apply {
            text = "Opening apps, tapping, calls, texts and searches go straight to an online model: much faster. " +
                "Coding and building still go to your agent. Model (empty: the one you picked for your chat; " +
                "if none is picked, Maya asks you in the chat):"
            setPadding(0, pad / 2, 0, pad / 4)
        }
        // (phone test 20: plain fields that take Backspace and Delete, each with a clear button: ModelField)
        val modelField = ModelField.make(this, "vendor/model, as OpenRouter lists it", // (PR-1: an example only)
            QuickSettings.model(this@MayaSettingsActivity))
        val model = modelField.box
        // AG-1, r19: the planner model (reads the request first, asks what's unclear, checks the result at the end)
        val planInfo = android.widget.TextView(this).apply {
            text = "Planner model: reads your request first, asks you what's unclear, and checks the result at the end " +
                "(empty: the same model as above):"
            setPadding(0, pad / 2, 0, pad / 4)
        }
        val plannerField = ModelField.make(this, "same model", QuickSettings.planner(this@MayaSettingsActivity))
        val planner = plannerField.box
        box.addView(on)
        box.addView(info)
        box.addView(modelField.row)
        box.addView(planInfo)
        box.addView(plannerField.row)
        val scroll = ModelField.scrolling(this, box)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Quick helper")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                QuickSettings.set(this, on.isChecked, model.text.toString())
                QuickSettings.setPlanner(this, planner.text.toString())
                quick = QuickSettings.summary(on.isChecked, model.text.toString().trim()) + " · " +
                    QuickSettings.plannerSummary(planner.text.toString())
            }
            .setNeutralButton("Use my chat's model") { _, _ ->
                QuickSettings.set(this, on.isChecked, "")
                QuickSettings.setPlanner(this, planner.text.toString())
                quick = QuickSettings.summary(on.isChecked, "") + " · " + QuickSettings.plannerSummary(planner.text.toString())
            }
            .setNegativeButton("Cancel", null)
            .create()
        ModelField.keepAboveKeyboard(dialog, scroll, listOf(model, planner))
        dialog.show()
    }

    private fun toggle(f: ExtraFeature, value: Boolean) {
        features.set(f, value)
        on[f] = value
        if (f == ExtraFeature.ANSWER_CALLS) LegacyBridge.callsChanged()
        if (value) setUp(f) // switched on: straight to its setup, where there is one
    }

    /** The existing screen that sets a feature up, if there is one yet. */
    private fun setUp(f: ExtraFeature) {
        // PC-2: Background mode isn't offered before Android 13 (its row shows why)
        if (f == ExtraFeature.BACKGROUND && !WorkMode.showBackgroundOption(android.os.Build.VERSION.SDK_INT)) return
        when (f) {
            ExtraFeature.BACKGROUND -> LegacyBridge.openOldSettings(this, "background")
            // LM-1 phone-test fix: the catalogue sorted by this phone's memory, not the older list
            ExtraFeature.LOCAL_MODELS -> startActivity(Intent(this, ModelsActivity::class.java))
            ExtraFeature.MORE_AGENTS -> LegacyBridge.openOldSettings(this, "agents")
            ExtraFeature.ANSWER_CALLS -> startActivity(Intent(this, AnswerCallsActivity::class.java))
            // MA-1: the mini apps Maya made (the user's model wrote them), with their widgets
            ExtraFeature.MINI_APPS -> startActivity(Intent(this, app.maya.miniapp.MiniAppsActivity::class.java))
            ExtraFeature.MEMORY -> Unit // TODO(ME-1): its screen
        }
    }

    private fun tab(t: MainTab) {
        when (t) {
            MainTab.HOME -> {
                startActivity(HomeActivity.open(this).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                overridePendingTransition(0, 0)
                finish()
            }
            MainTab.TASKS -> LegacyBridge.openTasks(this)
            MainTab.SETTINGS -> Unit
        }
    }
}

@Composable
fun SettingsScreen(
    brainStatus: String,
    voiceStatus: String,
    isOn: (ExtraFeature) -> Boolean,
    onBrain: () -> Unit,
    onVoice: () -> Unit,
    onShowMeHow: () -> Unit,
    onToggle: (ExtraFeature, Boolean) -> Unit,
    onSetUp: (ExtraFeature) -> Unit,
    onMore: () -> Unit,
    onAbout: () -> Unit,
    onTab: (MainTab) -> Unit,
    quickStatus: String = "",
    onQuick: () -> Unit = {},
    workStatus: String = "",
    onWork: () -> Unit = {},
    /** PC-2, UX-4: Background is offered on this phone (Android 13+); else its row is one line saying why. */
    backgroundOffered: Boolean = true,
    /** SM-1: "Fewer checks while testing" (on by default). */
    fewerChecks: Boolean = true,
    onFewerChecks: (Boolean) -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MayaColors.Ground)
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(MayaShapes.Card)
                    .background(MayaColors.Surface)
                    .border(1.dp, MayaColors.Border, MayaShapes.Card),
            ) {
                LinkRow(Glyph.SPARKLE, MayaTints.AccentSoft, MayaColors.Accent, "Maya's brain", brainStatus, onBrain)
                HorizontalDivider(color = MayaColors.Border, modifier = Modifier.padding(start = 76.dp))
                // AG-1: Maya's quick helper for phone tasks (on by default) and its model
                LinkRow(Glyph.PLAY, MayaTints.TealSoft, MayaColors.Teal, "Quick helper", quickStatus, onQuick)
                HorizontalDivider(color = MayaColors.Border, modifier = Modifier.padding(start = 76.dp))
                // UX-4: Watch or Background by default (each chat: the chip on its message box)
                LinkRow(Glyph.PLAY, MayaTints.AccentSoft, MayaColors.Accent, "How Maya works", workStatus, onWork)
                HorizontalDivider(color = MayaColors.Border, modifier = Modifier.padding(start = 76.dp))
                LinkRow(Glyph.MIC, MayaTints.TealSoft, MayaColors.Teal, "Voice", voiceStatus, onVoice)
                HorizontalDivider(color = MayaColors.Border, modifier = Modifier.padding(start = 76.dp))
                LinkRow(Glyph.PLAY, MayaTints.AmberSoft, MayaTints.AmberLine, "Show me how", "Replay the tour", onShowMeHow)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Extra features", style = MaterialTheme.typography.titleLarge, color = MayaColors.Ink)
                Text(
                    "Turn on only what you need. Maya will also offer them when a task needs one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MayaColors.Quiet,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val taps = FeatureRowTaps(onToggle, onSetUp)
                for (f in ExtraFeature.entries) {
                    val (glyph, _, line) = featureLook(f)
                    if (f == ExtraFeature.BACKGROUND && !backgroundOffered) {
                        // PC-2, UX-4: no switch on Android 11 and 12, only why
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(MayaShapes.Card)
                                .background(MayaColors.Surface)
                                .border(1.dp, MayaColors.Border, MayaShapes.Card)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            GlyphIcon(glyph, MayaColors.Quiet)
                            Column(Modifier.weight(1f)) {
                                Text(f.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Quiet)
                                Text(WorkMode.OLD_PHONE, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
                            }
                        }
                    } else {
                        // UX-6: the name opens the feature's page; only the switch turns it on or off
                        PageSwitchRow(
                            title = f.title,
                            subtitle = f.subtitle,
                            checked = isOn(f),
                            onCheckedChange = { taps.onSwitch(f, it) },
                            onRowClick = taps.rowAction(f),
                            icon = { GlyphIcon(glyph, line) },
                        )
                        if (isOn(f) && SettingsRules.hasSetUp(f)) {
                            TextButton(onClick = { onSetUp(f) }, modifier = Modifier.padding(start = 8.dp)) {
                                Text("Set up", color = MayaColors.Accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            // SM-1: Maya's checks while testing (on: Maya asks only before deleting, paying, or calling, texting or
            // emailing someone; off: every check, for later)
            PageSwitchRow(
                title = app.maya.approvals.SafetyMode.TITLE,
                subtitle = app.maya.approvals.SafetyMode.SUBTITLE,
                checked = fewerChecks,
                onCheckedChange = onFewerChecks,
                onRowClick = null,
                icon = { GlyphIcon(Glyph.SETTINGS, MayaColors.Accent) },
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(MayaShapes.Card)
                    .background(MayaColors.Surface)
                    .border(1.dp, MayaColors.Border, MayaShapes.Card),
            ) {
                LinkRow(Glyph.SETTINGS, MayaTints.AccentSoft, MayaColors.Accent, "More settings", "Everything else", onMore)
                HorizontalDivider(color = MayaColors.Border, modifier = Modifier.padding(start = 76.dp))
                LinkRow(Glyph.HELP, MayaTints.AccentSoft, MayaColors.Accent, "About Maya", null, onAbout)
            }
        }
        MainTabBar(selected = MainTab.SETTINGS, onSelect = onTab)
    }
}

private fun featureLook(f: ExtraFeature): Triple<Glyph, Color, Color> = when (f) {
    ExtraFeature.BACKGROUND -> Triple(Glyph.REPEAT, MayaTints.TealSoft, MayaColors.Teal)
    ExtraFeature.MEMORY -> Triple(Glyph.SEARCH, MayaTints.AccentSoft, MayaColors.Accent)
    ExtraFeature.MINI_APPS -> Triple(Glyph.GRID, MayaTints.AmberSoft, MayaTints.AmberLine)
    ExtraFeature.LOCAL_MODELS -> Triple(Glyph.CHIP, MayaTints.TealSoft, MayaColors.Teal)
    ExtraFeature.MORE_AGENTS -> Triple(Glyph.PROMPT, MayaTints.AccentSoft, MayaColors.Ink)
    ExtraFeature.ANSWER_CALLS -> Triple(Glyph.PHONE, MayaTints.TealSoft, MayaColors.Teal)
}

@Composable
private fun LinkRow(glyph: Glyph, bg: Color, line: Color, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconTile(tint = bg) { GlyphIcon(glyph, line) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
        }
        GlyphIcon(Glyph.CHEVRON, MayaColors.Quiet, size = 18.dp)
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun SettingsPreview() {
    MayaTheme {
        SettingsScreen("OpenRouter · connected", "How Maya listens and speaks", { false }, {}, {}, {}, { _, _ -> }, {}, {}, {}, {})
    }
}
