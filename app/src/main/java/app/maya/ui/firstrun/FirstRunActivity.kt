package app.maya.ui.firstrun

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.maya.ui.home.HomeActivity
import app.maya.ui.home.Suggestion
import app.maya.ui.permission.PermissionGuideActivity
import app.maya.ui.permission.PermissionKind
import app.maya.ui.theme.MayaTheme
import kotlinx.coroutines.delay

/**
 * UX-1: the guided first run (Welcome, How it works, Connect Maya's brain, First task). Shown on first launch only
 * (FirstRunPrefs); UX-7: "Show me how" in Settings and the help button on Home replay it ([replay]).
 * At the end it hands over to Home.
 */
class FirstRunActivity : ComponentActivity() {
    private var state by mutableStateOf(FirstRunState())
    private var connected by mutableStateOf(false)
    private var notice by mutableStateOf<String?>(null)
    private var resumes by mutableIntStateOf(0)
    private var replay = false
    private val signIn: BrainSignIn = DefaultBrainSignIn
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        replay = intent.getBooleanExtra(EXTRA_REPLAY, false)
        if (savedInstanceState != null) {
            state = FirstRunState(
                step = FirstRunStep.entries[savedInstanceState.getInt(STATE_STEP, 0)],
                choice = BrainChoice.entries[savedInstanceState.getInt(STATE_CHOICE, 0)],
                signInStarted = savedInstanceState.getBoolean(STATE_STARTED, false),
            )
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        setContent {
            MayaTheme {
                // after a sign-in: its answer can come a few seconds after the user is back, so look again for a while
                LaunchedEffect(state.step, state.signInStarted, resumes) {
                    if (state.step != FirstRunStep.CONNECT_BRAIN) return@LaunchedEffect
                    repeat(if (state.signInStarted) 60 else 1) {
                        recheck()
                        if (state.step != FirstRunStep.CONNECT_BRAIN) return@LaunchedEffect
                        delay(1000)
                    }
                }
                FirstRunFlow(
                    state = state,
                    connected = connected,
                    notice = notice,
                    onNext = { state = state.next() },
                    onBack = ::back,
                    onUsedBefore = { finishTour(null) },
                    onPick = {
                        state = state.pick(it)
                        notice = null
                        recheck()
                    },
                    onSignIn = ::startSignIn,
                    onHaveKey = {
                        state = state.signInStarted()
                        signIn.useKey(this)
                    },
                    onTry = ::finishTour,
                    onDone = { finishTour(null) },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_STEP, state.step.ordinal)
        outState.putInt(STATE_CHOICE, state.choice.ordinal)
        outState.putBoolean(STATE_STARTED, state.signInStarted)
    }

    override fun onResume() {
        super.onResume()
        signIn.refresh(this)
        resumes++ // (restarts the look-again loop above)
        recheck()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // back from the permission guide with Maya's switch on: sign in again, by itself (UX-4)
        if (intent.getBooleanExtra(EXTRA_RESUME_SIGN_IN, false)) resumeSignIn(tries = 10)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun recheck() {
        connected = signIn.isConnected(this, state.choice)
        state = state.onReturn(connected)
    }

    private fun back() {
        val b = state.back()
        if (b != null) {
            state = b
            notice = null
        } else if (replay) {
            finish()
        } else {
            moveTaskToBack(true) // the tour is Maya's first screen until it's done
        }
    }

    private fun startSignIn() {
        notice = null
        when (signIn.start(this, state.choice)) {
            BrainSignIn.Start.Opened -> state = state.signInStarted()
            BrainSignIn.Start.NeedsAccessibility -> PermissionGuideActivity.start(
                this,
                PermissionKind.ACCESSIBILITY,
                why = "To finish signing in, Maya needs one switch turned on. You only do this once.",
                resume = Intent(this, FirstRunActivity::class.java)
                    .putExtra(EXTRA_RESUME_SIGN_IN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    /** The switch was just turned on; the part of Maya that takes the sign-in may need a moment to start. */
    private fun resumeSignIn(tries: Int) {
        if (isFinishing || isDestroyed) return
        when (signIn.start(this, state.choice)) {
            BrainSignIn.Start.Opened -> state = state.signInStarted()
            BrainSignIn.Start.NeedsAccessibility ->
                if (tries > 1) main.postDelayed({ resumeSignIn(tries - 1) }, 500)
                else notice = "Maya is still starting. Tap Sign in again in a moment."
        }
    }

    /** End of the tour: Home, with the chosen first task in its message box (sent when the user presses Send). */
    private fun finishTour(task: Suggestion?) {
        FirstRunPrefs.markDone(this)
        startActivity(if (task != null) HomeActivity.fillIntent(this, task.text, task.id) else HomeActivity.open(this))
        overridePendingTransition(0, 0)
        finish()
    }

    companion object {
        /** Opened again from Settings or Home's help button: Back from the first screen closes it. */
        const val EXTRA_REPLAY = "replay"
        const val EXTRA_RESUME_SIGN_IN = "resume_sign_in"
        private const val STATE_STEP = "step"
        private const val STATE_CHOICE = "choice"
        private const val STATE_STARTED = "started"

        /** UX-7: the tour again, from its first screen. */
        @JvmStatic
        fun replay(c: Context): Intent = Intent(c, FirstRunActivity::class.java).putExtra(EXTRA_REPLAY, true)
    }
}
