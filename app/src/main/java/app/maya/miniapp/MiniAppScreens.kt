package app.maya.miniapp

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.maya.MiniAppGlue
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme

/** MA-1: the mini apps as a list of cards; [onPick] for a tap, [actions] for the buttons under each (none: no buttons). */
@Composable
fun MiniAppList(
    heading: String,
    note: String,
    apps: List<MiniAppStore.App>,
    empty: String,
    onPick: (MiniAppStore.App) -> Unit,
    actions: List<Pair<String, (MiniAppStore.App) -> Unit>> = emptyList(),
) {
    Column(
        Modifier.fillMaxSize().background(MayaColors.Ground).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(heading, style = MaterialTheme.typography.headlineMedium, color = MayaColors.Ink)
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
        if (apps.isEmpty()) Text(empty, style = MaterialTheme.typography.bodyLarge, color = MayaColors.Quiet, modifier = Modifier.padding(top = 12.dp))
        for (a in apps) {
            Column(
                Modifier.fillMaxWidth().clip(MayaShapes.Card).background(MayaColors.Surface)
                    .border(1.dp, MayaColors.Border, MayaShapes.Card).clickable(role = Role.Button) { onPick(a) }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Text(a.manifest.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MayaColors.Ink)
                if (a.manifest.description.isNotBlank()) Text(a.manifest.description, style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
                if (actions.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    for ((label, act) in actions) TextButton(onClick = { act(a) }) { Text(label, color = if (label.startsWith("Delete")) MayaColors.Danger else MayaColors.Accent) }
                }
            }
        }
    }
}

/** MA-1: "My mini apps": open one, add its widget, or delete it (asked first). */
class MiniAppsActivity : ComponentActivity() {
    private var apps by mutableStateOf(emptyList<MiniAppStore.App>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MayaTheme {
                var doomed by remember { mutableStateOf<MiniAppStore.App?>(null) }
                MiniAppList(
                    heading = "My mini apps",
                    note = "Small tools Maya made for you. Ask Maya to build another, or to change one.",
                    apps = apps,
                    empty = "No mini apps yet. Ask Maya: \u201cBuild me a widget to track my expenses.\u201d",
                    onPick = { startActivity(MiniAppActivity.intent(this, it.manifest.id)) },
                    actions = listOf(
                        "Add widget" to { a: MiniAppStore.App -> startActivity(MiniAppActivity.intent(this, a.manifest.id).putExtra(MiniAppActivity.EXTRA_PIN, true)) },
                        "Delete" to { a: MiniAppStore.App -> doomed = a },
                    ),
                )
                doomed?.let { a ->
                    AlertDialog(
                        onDismissRequest = { doomed = null },
                        title = { Text("Delete \u201c${a.manifest.name}\u201d?") },
                        text = { Text("Its data and pictures go too. This can't be undone.") },
                        confirmButton = {
                            TextButton(onClick = {
                                MiniAppGlue.store(this).delete(a.manifest.id)
                                MiniAppWidget.refresh(this, a.manifest.id)
                                doomed = null
                                reload()
                            }) { Text("Delete", color = MayaColors.Danger) }
                        },
                        dismissButton = { TextButton(onClick = { doomed = null }) { Text("Keep it") } },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        apps = MiniAppGlue.store(this).list()
    }
}

/** WI-3: a "Maya mini app" widget was placed: which mini app it shows (Maya's own pin request picks it by itself). */
class MiniAppWidgetConfig : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val w = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, w))
        if (w == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val store = MiniAppGlue.store(this)
        val apps = store.list()
        // (placed by Maya's own request: the app it asked for; one mini app only: that one)
        val auto = MiniAppWidget.pendingPin(this)?.takeIf { p -> apps.any { it.manifest.id == p } }
            ?: apps.singleOrNull()?.manifest?.id
        if (auto != null && (MiniAppWidget.appOf(this, w) == null || MiniAppWidget.pendingPin(this) != null)) {
            done(w, auto)
            return
        }
        enableEdgeToEdge()
        setContent {
            MayaTheme {
                MiniAppList(
                    heading = "Show which mini app?",
                    note = "The widget shows its summary; a tap opens it.",
                    apps = apps,
                    empty = "No mini apps yet. Ask Maya: \u201cBuild me a widget to track my expenses.\u201d",
                    onPick = { done(w, it.manifest.id) },
                )
            }
        }
    }

    private fun done(w: Int, app: String) {
        MiniAppWidget.assign(this, w, app)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, w))
        finish()
    }
}

/**
 * MA-4: "Add to a Maya mini app" in Android's share sheet (pictures): the picture is copied into the chosen mini app's
 * own folder and handed to its maya.onShare. Straight to the one app that takes pictures, else a choice ([ShareRoute]).
 */
class MiniAppShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = sharedUri(intent)
        if (uri == null) {
            Toast.makeText(this, "Nothing to add: share a picture.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val apps = MiniAppGlue.store(this).list()
        when (val r = ShareRoute.pick(apps.map { it.manifest }, intent.type)) {
            is ShareRoute.Route.None -> {
                Toast.makeText(this, "No mini apps yet. Ask Maya to build one, then share again.", Toast.LENGTH_LONG).show()
                finish()
            }
            is ShareRoute.Route.Direct -> deliver(r.id, uri)
            is ShareRoute.Route.Choose -> {
                enableEdgeToEdge()
                setContent {
                    MayaTheme {
                        MiniAppList(
                            heading = "Add to which mini app?",
                            note = "",
                            apps = apps.filter { it.manifest.id in r.ids },
                            empty = "",
                            onPick = { deliver(it.manifest.id, uri) },
                        )
                    }
                }
            }
        }
    }

    private fun deliver(id: String, uri: Uri) {
        val store = MiniAppGlue.store(this)
        val mime = intent.type ?: contentResolver.getType(uri)
        Thread({
            try {
                val rel = MiniAppActivity.copyIn(this, store, id, uri, mime)
                runOnUiThread {
                    startActivity(MiniAppActivity.intent(this, id).putExtra(MiniAppActivity.EXTRA_SHARE, rel).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Couldn't add that picture: " + (e.message ?: "error"), Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }, "miniapp-share").start()
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun sharedUri(i: Intent?): Uri? {
            if (i == null || i.action != Intent.ACTION_SEND) return null
            return if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
    }
}
