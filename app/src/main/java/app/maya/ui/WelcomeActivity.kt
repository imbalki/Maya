package app.maya.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.maya.ui.components.ProgressDots
import app.maya.ui.components.PrimaryButton
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaTheme

/**
 * UX-1: first screen of the guided first run. Not the launcher yet: the tour screens that follow (how it works,
 * connect Maya's brain, first task) are still to come, so for now "Get started" just closes this screen.
 */
class WelcomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MayaTheme {
                WelcomeScreen(onGetStarted = { finish() })
            }
        }
    }
}

@Composable
fun WelcomeScreen(onGetStarted: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MayaColors.Ground)
            .safeDrawingPadding()
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Text(
            "Meet Maya",
            style = MaterialTheme.typography.displaySmall,
            color = MayaColors.Ink,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Ask in your own words. Maya uses your phone's apps for you, and asks before anything important.",
            style = MaterialTheme.typography.bodyLarge,
            color = MayaColors.Quiet,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(1f))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            ProgressDots(count = 4, current = 0)
            PrimaryButton(text = "Get started", onClick = onGetStarted)
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun WelcomePreview() {
    MayaTheme { WelcomeScreen(onGetStarted = {}) }
}
