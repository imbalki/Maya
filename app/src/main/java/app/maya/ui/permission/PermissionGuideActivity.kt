package app.maya.ui.permission

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maya.ui.components.Glyph
import app.maya.ui.components.GlyphIcon
import app.maya.ui.components.MayaTints
import app.maya.ui.components.PrimaryButton
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme

/**
 * UX-4: the permission guide. Explains one missing switch with a picture, opens the exact page of the phone's
 * settings ("Take me there"), and when the switch is on, goes on with the task that needed it by itself: the
 * task's [EXTRA_RESUME] screen opens and this one closes. Any task can use it through [start].
 */
class PermissionGuideActivity : ComponentActivity() {
    private lateinit var kind: PermissionKind
    private var purpose: String? = null
    private var why: String? = null
    private var resume: Intent? = null
    private lateinit var logic: PermissionGuideLogic
    private var stillOff by mutableStateOf(false)
    private var devShown by mutableStateOf(true)
    private val main = Handler(Looper.getMainLooper())
    private var watchUntil = 0L
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val k = PermissionKind.fromName(intent.getStringExtra(EXTRA_KIND))
        if (k == null) {
            finish()
            return
        }
        kind = k
        purpose = intent.getStringExtra(EXTRA_PURPOSE)
        why = intent.getStringExtra(EXTRA_WHY)
        resume = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESUME, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESUME)
        }
        logic = PermissionGuideLogic(savedInstanceState?.getBoolean(STATE_SENT) ?: false)
        if (savedInstanceState == null && logic.onOpen(PermissionChecks.isOn(this, kind)) == PermissionGuideLogic.Action.RESUME) {
            goOn()
            return
        }
        setContent {
            MayaTheme {
                PermissionGuideScreen(
                    kind = kind,
                    why = why ?: kind.why(purpose),
                    steps = kind.steps(devShown),
                    stillOff = stillOff,
                    onTakeMeThere = ::takeMeThere,
                    onNotNow = { finish() },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::logic.isInitialized) outState.putBoolean(STATE_SENT, logic.sentToSettings)
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(watch)
        if (!::kind.isInitialized || isFinishing) return
        devShown = PermissionChecks.developerOptionsShown(this)
        when (logic.onResume(PermissionChecks.isOn(this, kind))) {
            PermissionGuideLogic.Action.RESUME -> goOn()
            PermissionGuideLogic.Action.STILL_OFF -> stillOff = true
            PermissionGuideLogic.Action.NONE -> Unit
        }
    }

    override fun onStop() {
        super.onStop()
        // While the user is in the phone's settings: as soon as the switch is on, come back by itself (Maya's
        // accessibility service lets it open a screen from the background; elsewhere pressing back does it).
        if (::logic.isInitialized && logic.sentToSettings && !isFinishing) {
            watchUntil = System.currentTimeMillis() + WATCH_MS
            main.postDelayed(watch, 1000)
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(watch)
        super.onDestroy()
    }

    private val watch: Runnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (PermissionChecks.isOn(this@PermissionGuideActivity, kind)) {
                try {
                    startActivity(
                        Intent(this@PermissionGuideActivity, PermissionGuideActivity::class.java)
                            .putExtras(intent)
                            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                    )
                } catch (_: Exception) {
                    // the user presses back instead
                }
                return
            }
            if (System.currentTimeMillis() < watchUntil) main.postDelayed(this, 1000)
        }
    }

    private fun takeMeThere() {
        logic.onTakeMeThere()
        stillOff = false
        // phone test 7: the accessibility service, once on, brings this guide back by itself
        ReturnAfterGrant.expect(kind, Intent(this, PermissionGuideActivity::class.java).putExtras(intent))
        if (!PermissionChecks.open(this, kind)) {
            ReturnAfterGrant.clear()
            stillOff = true
        }
    }

    /** The switch is on: the task goes on, and the guide closes. */
    private fun goOn() {
        if (resumed) return
        resumed = true
        ReturnAfterGrant.clear()
        main.removeCallbacks(watch)
        resume?.let {
            try {
                startActivity(it)
            } catch (_: Exception) {
                // nothing to go back to
            }
        }
        setResult(Activity.RESULT_OK)
        finish()
    }

    companion object {
        const val EXTRA_KIND = "kind"
        const val EXTRA_PURPOSE = "purpose"
        const val EXTRA_WHY = "why"
        const val EXTRA_RESUME = "resume"
        private const val STATE_SENT = "sent"
        private const val WATCH_MS = 3 * 60_000L

        /**
         * Shows the guide for [kind]. [purpose] reads after "To" ("book your cab"); [why] replaces the whole line
         * when given. [resume] is started once the switch is on (use FLAG_ACTIVITY_SINGLE_TOP or CLEAR_TOP to reach
         * a screen that's already open); without it the guide just closes.
         */
        @JvmStatic
        fun start(c: Context, kind: PermissionKind, purpose: String? = null, resume: Intent? = null, why: String? = null) {
            val i = Intent(c, PermissionGuideActivity::class.java)
                .putExtra(EXTRA_KIND, kind.name)
                .putExtra(EXTRA_PURPOSE, purpose)
                .putExtra(EXTRA_WHY, why)
                .putExtra(EXTRA_RESUME, resume)
            if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
        }
    }
}

@Composable
fun PermissionGuideScreen(
    kind: PermissionKind,
    why: String,
    steps: List<String>,
    stillOff: Boolean,
    onTakeMeThere: () -> Unit,
    onNotNow: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MayaColors.Ground)
            .safeDrawingPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MayaColors.Surface)
                    .border(1.dp, MayaColors.Border, CircleShape)
                    .clickable(onClick = onNotNow)
                    .semantics { contentDescription = "Not now" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.CLOSE, MayaColors.Ink, size = 20.dp) }
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("One thing first", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
                Text(why, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
            }
            SettingsPicture(kind)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps.forEachIndexed { i, s -> NumberedStep(i + 1, s) }
            }
            if (stillOff) {
                Text(
                    "It's still off. Tap Take me there and turn on ${kind.switchLabel}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MayaColors.AmberText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MayaShapes.Card)
                        .background(MayaColors.AmberBg)
                        .padding(14.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlyphIcon(Glyph.LOCK, MayaColors.Teal, size = 18.dp)
                Text("Maya still asks before it sends, pays or deletes.", style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PrimaryButton(text = "Take me there", onClick = onTakeMeThere)
            TextButton(onClick = onNotNow, modifier = Modifier.heightIn(min = 44.dp)) {
                Text("Not now", color = MayaColors.Accent, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun NumberedStep(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(MayaTints.AccentSoft),
            contentAlignment = Alignment.Center,
        ) { Text("$n", color = MayaColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Ink)
    }
}

/**
 * The picture: the phone's settings page with Maya's row marked, an arrow to its switch and the words "Turn on".
 * Drawn with simple shapes (mockup PermissionNeeded).
 */
@Composable
fun SettingsPicture(kind: PermissionKind) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(216.dp)
            .semantics {
                contentDescription =
                    "Picture: the phone's ${kind.screenName} page with a row named Maya. An arrow points at its switch."
            },
    ) {
        // the phone
        Column(
            Modifier
                .offset(x = 16.dp)
                .width(220.dp)
                .height(236.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(MayaColors.Surface)
                .border(2.dp, MayaColors.Ink, RoundedCornerShape(26.dp))
                .padding(start = 12.dp, end = 12.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlyphIcon(Glyph.BACK, MayaColors.Ink, size = 16.dp)
                Text(kind.screenName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink, maxLines = 1)
            }
            GreyRow(70)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MayaTints.AccentSoft)
                    .border(1.5.dp, MayaColors.Accent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).background(MayaColors.Accent),
                    contentAlignment = Alignment.Center,
                ) { Text("M", color = MayaColors.Surface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                Text(
                    if (kind == PermissionKind.WIRELESS_DEBUGGING) "Wireless debugging" else "Maya",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink, modifier = Modifier.weight(1f), maxLines = 1,
                )
                Box(Modifier.width(34.dp).height(20.dp).clip(RoundedCornerShape(10.dp)).background(MayaTints.Off)) {
                    Box(Modifier.offset(x = 3.dp, y = 3.dp).size(14.dp).clip(CircleShape).background(MayaColors.Surface))
                }
            }
            GreyRow(90)
        }
        // the arrow to the switch, and its words
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            drawLine(
                MayaColors.Accent,
                start = Offset(250 * d, 178 * d),
                end = Offset(214 * d, 124 * d),
                strokeWidth = 3 * d,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * d, 8 * d)),
            )
            drawCircle(MayaColors.Accent, 5 * d, Offset(212 * d, 120 * d))
        }
        Text(
            "Turn on",
            color = MayaColors.Surface,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .offset(x = 232.dp, y = 178.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MayaColors.Accent)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun GreyRow(width: Int) {
    Row(
        Modifier.height(40.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).background(MayaColors.Border))
        Box(Modifier.width(width.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(MayaColors.Border))
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun PermissionGuidePreview() {
    MayaTheme {
        PermissionGuideScreen(
            PermissionKind.ACCESSIBILITY, PermissionKind.ACCESSIBILITY.why("book your cab"),
            PermissionKind.ACCESSIBILITY.steps(), stillOff = false, onTakeMeThere = {}, onNotNow = {},
        )
    }
}
