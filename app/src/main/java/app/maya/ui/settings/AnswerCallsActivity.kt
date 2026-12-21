package app.maya.ui.settings

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.maya.LegacyBridge
import app.maya.calls.IncomingCalls
import app.maya.ui.components.PrimaryButton
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaTheme

/**
 * "Answer calls for me" (phone test 12, user request): what it does, in plain words, then one button that asks
 * Android for what it needs (each permission says why first). Off by default; the switch is in Settings → Extra
 * features. First version: Maya's notification shows who calls, with Answer, Decline and a text back. Maya doesn't
 * become your phone app.
 */
class AnswerCallsActivity : ComponentActivity() {
    private var on by mutableStateOf(false)
    private var allowed by mutableStateOf(emptySet<String>())

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        LegacyBridge.callsChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MayaTheme {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MayaColors.Ground)
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Text("Answer calls for me", style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
                    Text(
                        "When your phone rings, Maya shows who is calling with three buttons: Answer, Decline, and " +
                            "Text \u201c${IncomingCalls.REPLY}\u201d. Nothing happens unless you tap one.",
                        style = MaterialTheme.typography.bodyLarge, color = MayaColors.Ink,
                    )
                    Text(
                        "Maya doesn't become your phone app, and it doesn't talk to callers yet.",
                        style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet,
                    )
                    Text("What Maya needs", style = MaterialTheme.typography.titleLarge, color = MayaColors.Ink)
                    for ((perm, why) in IncomingCalls.WHY) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (perm in allowed) "\u2713" else "\u2022", color = if (perm in allowed) MayaColors.Teal else MayaColors.Quiet,
                                fontWeight = FontWeight.Bold)
                            Text(why, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Ink)
                        }
                    }
                    val missing = IncomingCalls.WHY.map { it.first }.filter { it !in allowed }
                    if (!on || missing.isNotEmpty()) {
                        PrimaryButton(
                            text = if (on) "Allow what's missing" else "Turn on",
                            onClick = {
                                Features.of(this@AnswerCallsActivity).set(ExtraFeature.ANSWER_CALLS, true)
                                on = true
                                LegacyBridge.callsChanged()
                                if (missing.isNotEmpty()) ask.launch(missing.toTypedArray())
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text("On. Maya shows your calls.", color = MayaColors.Teal, fontWeight = FontWeight.SemiBold)
                    }
                    if (on) {
                        TextButton(onClick = {
                            Features.of(this@AnswerCallsActivity).set(ExtraFeature.ANSWER_CALLS, false)
                            on = false
                            LegacyBridge.callsChanged()
                        }) { Text("Turn off", color = MayaColors.Accent, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        on = Features.of(this).isOn(ExtraFeature.ANSWER_CALLS)
        allowed = IncomingCalls.WHY.map { it.first }
            .filter { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()
    }
}
