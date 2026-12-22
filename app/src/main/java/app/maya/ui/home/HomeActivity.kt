package app.maya.ui.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.maya.LegacyBridge
import app.maya.ui.firstrun.FirstRunActivity
import app.maya.ui.permission.PermissionChecks
import app.maya.ui.permission.PermissionGuideActivity
import app.maya.ui.permission.PermissionKind
import app.maya.ui.settings.MayaSettingsActivity
import app.maya.ui.theme.MayaTheme

/**
 * UX-5: the new Home. Suggestions, a big mic and one text box; the three tabs Home, Tasks and Settings. A task that
 * needs a switch that's off goes through the permission guide first (UX-3, UX-4) and comes back here to run.
 */
class HomeActivity : ComponentActivity() {
    private var text by mutableStateOf("")

    /** The suggestion the box was filled from (UX-5), so Send checks its switches first; null once the box is empty. */
    private var picked by mutableStateOf<String?>(null)
    private var running by mutableIntStateOf(0)
    private var miniApps by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Home is Maya's front screen: Back leaves Maya, as from a phone's home screen
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })
        setContent {
            MayaTheme {
                HomeScreen(
                    text = text,
                    onTextChange = {
                        text = it
                        if (it.isBlank()) picked = null
                    },
                    running = running,
                    onSuggestion = ::fill, // (phone test 10: fills the box only; Send runs it)
                    onSend = ::sendTyped,
                    onMic = { LegacyBridge.talk(this) },
                    onHelp = { startActivity(FirstRunActivity.replay(this)) },
                    onRunning = { LegacyBridge.openTasks(this) },
                    onTab = ::tab,
                    miniApps = miniApps,
                    onMiniApps = { startActivity(Intent(this, app.maya.miniapp.MiniAppsActivity::class.java)) },
                )
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        running = LegacyBridge.runningCount(this)
        miniApps = try {
            app.maya.MiniAppGlue.store(this).list().size
        } catch (e: Exception) {
            0
        }
    }

    /**
     * A task handed over: from the tour's last screen (it fills the box: the user presses Send, phone test 10), or back
     * from the permission guide after the user pressed Send (it runs).
     */
    private fun handle(i: Intent?) {
        i?.getStringExtra(EXTRA_FILL_TASK)?.let { task ->
            i.removeExtra(EXTRA_FILL_TASK) // (once)
            val s = Suggestions.byId(i.getStringExtra(EXTRA_SUGGESTION))
            if (s != null) fill(s) else text = task
            return
        }
        val task = i?.getStringExtra(EXTRA_RUN_TASK) ?: return
        i.removeExtra(EXTRA_RUN_TASK) // (once)
        val s = Suggestions.byId(i.getStringExtra(EXTRA_SUGGESTION))
        run(task, s?.needs ?: emptySet(), s?.purpose, s?.id)
    }

    /** UX-5, phone test 10: a suggestion's tap puts its words in the box; nothing is sent until the user presses Send. */
    private fun fill(s: Suggestion) {
        val f = Suggestions.tap(s)
        text = f.text
        picked = f.suggestionId
    }

    private fun sendTyped() {
        val t = text.trim()
        if (t.isEmpty()) return
        val s = Suggestions.picked(t, picked)
        if (s != null) { // (filled from a suggestion: the switches it needs first, UX-3)
            text = ""
            picked = null
            run(t, s.needs, s.purpose, s.id)
            return
        }
        if (LegacyBridge.sendToChat(this, t)) text = ""
    }

    /**
     * UX-3/UX-4: runs the task now when every switch it needs is on; otherwise the guide asks for the first one
     * and, once it's on, sends the task back here (this screen is reused: single top).
     */
    private fun run(task: String, needs: Set<PermissionKind>, purpose: String?, id: String?) {
        val missing = PermissionKind.firstMissing(needs) { PermissionChecks.isOn(this, it) }
        if (missing == null) {
            LegacyBridge.sendToChat(this, task)
            return
        }
        PermissionGuideActivity.start(this, missing, purpose, runIntent(this, task, id))
    }

    private fun tab(t: MainTab) {
        when (t) {
            MainTab.HOME -> Unit
            MainTab.TASKS -> LegacyBridge.openTasks(this)
            MainTab.SETTINGS -> {
                startActivity(Intent(this, MayaSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                overridePendingTransition(0, 0)
            }
        }
    }

    companion object {
        const val EXTRA_RUN_TASK = "run_task"
        const val EXTRA_SUGGESTION = "suggestion"
        const val EXTRA_FILL_TASK = "fill_task"

        /** Opens Home with [task] in its message box, for the user to edit and send (the tour's first task). */
        @JvmStatic
        fun fillIntent(c: Context, task: String, suggestionId: String?): Intent =
            Intent(c, HomeActivity::class.java)
                .putExtra(EXTRA_FILL_TASK, task)
                .putExtra(EXTRA_SUGGESTION, suggestionId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Opens Home (the one that's open, if any) and runs [task] there. */
        @JvmStatic
        fun runIntent(c: Context, task: String, suggestionId: String?): Intent =
            Intent(c, HomeActivity::class.java)
                .putExtra(EXTRA_RUN_TASK, task)
                .putExtra(EXTRA_SUGGESTION, suggestionId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Home again, on top of Maya's other screens. */
        @JvmStatic
        fun open(c: Context): Intent =
            Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
