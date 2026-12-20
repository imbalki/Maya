package app.maya.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes

/** The one main action on a screen: a full-width 56dp pill in the accent colour. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MayaShapes.Pill,
        colors = ButtonDefaults.buttonColors(
            containerColor = MayaColors.Accent,
            contentColor = MayaColors.Surface,
            disabledContainerColor = MayaColors.Border,
            disabledContentColor = MayaColors.Quiet,
        ),
        modifier = modifier.fillMaxWidth().height(56.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
