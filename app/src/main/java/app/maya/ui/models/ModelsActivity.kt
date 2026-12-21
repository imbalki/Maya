package app.maya.ui.models

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.maya.LegacyBridge
import app.maya.LocalEngine
import app.maya.models.ChipInfo
import app.maya.models.DownloadCancelled
import app.maya.models.Fit
import app.maya.models.Kind
import app.maya.models.LocalServer
import app.maya.models.MiniMarkdown
import app.maya.models.ModelCatalogue
import app.maya.models.ModelEntry
import app.maya.models.ModelText
import app.maya.models.OutsideServer
import app.maya.models.PhoneInfo
import app.maya.models.PhoneModelProvider
import app.maya.models.LocalServerArgs
import app.maya.models.RUNNABLE_NOW
import app.maya.models.modelFit
import app.maya.models.tiers
import app.maya.ui.components.SwitchRow
import app.maya.ui.theme.MayaColors
import app.maya.ui.theme.MayaShapes
import app.maya.ui.theme.MayaTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * LM-1, LM-2, LM-3, LM-5, LM-6, VO-5: models for this phone. Chat and voice models from the catalogue sorted by
 * what this phone's memory can hold, downloads with size and memory shown first, starting a model on Maya's
 * built-in server, a speed test whose result shows on the card, and a server of the user's own by address.
 */
class ModelsActivity : ComponentActivity() {
    private companion object {
        /** UX-6 phone test 5: less side padding on row buttons so they fit a 360 dp wide screen. */
        val RowPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var cat: ModelCatalogue
    private var ram = 0L
    private val free = mutableStateOf(0L)
    private val chip = ChipInfo.ofThisPhone()

    private val entries = mutableStateListOf<ModelEntry>()
    private val online = mutableStateOf(true)
    private val loading = mutableStateOf(true)
    private val voiceTab = mutableStateOf(false)
    private val showAll = mutableStateOf(false)
    private val progress = mutableStateMapOf<String, Float>()
    private val cancels = HashMap<String, AtomicBoolean>()
    private val messages = mutableStateMapOf<String, String>()
    private val busy = mutableStateMapOf<String, Boolean>()
    private val version = mutableStateOf(0) // bumped when files or results change
    private val confirm = mutableStateOf<ModelEntry?>(null)
    private val confirmDelete = mutableStateOf<ModelEntry?>(null)
    // LM-5 "Try it": the question box of the running model, its answer so far and the speed line
    private val tryOpen = mutableStateOf<String?>(null)
    private val tryQuestion = mutableStateOf("")
    private val tryAnswer = mutableStateOf("")
    private val tryLine = mutableStateOf("")
    private val tryBusy = mutableStateOf(false)
    private val runningId = mutableStateOf<String?>(null)
    private val serverUrl = mutableStateOf("")
    private val serverKey = mutableStateOf("")
    private val serverResult = mutableStateOf<OutsideServer.Result?>(null)
    private val serverBusy = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cat = ModelCatalogue(applicationContext)
        ram = PhoneInfo.totalRam(this)
        runningId.value = LocalServer.running?.entryId
        free.value = PhoneInfo.freeDisk(cat.root)
        load(refresh = false)
        setContent { MayaTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        // the model may have been stopped or started elsewhere meanwhile (e.g. the older list)
        runningId.value = LocalServer.running?.entryId
        version.value++
    }

    private fun ui(r: () -> Unit) {
        main.post(r)
    }

    private fun load(refresh: Boolean) {
        loading.value = true
        thread(name = "models-load") {
            val (list, on) = try {
                cat.load(refresh)
            } catch (e: Exception) {
                cat.seed() to false
            }
            ui {
                entries.clear(); entries.addAll(list); online.value = on; loading.value = false
            }
        }
    }

    private fun download(e: ModelEntry) {
        val cancel = AtomicBoolean(false)
        cancels[e.id] = cancel
        progress[e.id] = 0f
        messages.remove(e.id)
        thread(name = "models-download") {
            val msg = try {
                // LM-2: the Hub's checksums for this repo, when it answers (checked after the download)
                val withSums = try {
                    val tree = app.maya.models.HfApi.fetchTree(app.maya.models.DEFAULT_HTTP, e.repo, e.revision)
                    e.copy(files = e.files.map { f -> f.copy(sha256 = f.sha256 ?: tree.firstOrNull { it.path == f.path }?.sha256) })
                } catch (x: Exception) {
                    e
                }
                cat.downloader.download(withSums, { done, total -> ui { progress[e.id] = if (total > 0) done.toFloat() / total else 0f } }, cancel)
                null
            } catch (x: DownloadCancelled) {
                "Stopped. Download again to carry on from where it stopped."
            } catch (x: Exception) {
                "The download didn't finish: ${x.message}"
            }
            val left = PhoneInfo.freeDisk(cat.root)
            ui {
                progress.remove(e.id); cancels.remove(e.id)
                if (msg != null) messages[e.id] = msg
                free.value = left
                version.value++
            }
        }
    }

    private fun start(e: ModelEntry) {
        busy[e.id] = true
        messages[e.id] = "Loading the model. This can take a minute…"
        thread(name = "models-start") {
            val err = LocalServer.start(applicationContext, e, cat.downloader) { line -> ui { messages[e.id] = line } }
            ui {
                busy.remove(e.id)
                runningId.value = LocalServer.running?.entryId
                messages[e.id] = err ?: "Running on this phone. Test its speed, or let agents use it."
            }
        }
    }

    private fun benchmark(e: ModelEntry) {
        busy[e.id] = true
        messages[e.id] = "Testing its speed…"
        thread(name = "models-test") {
            val r = LocalServer.benchmark(applicationContext, cat.tests)
            ui {
                busy.remove(e.id)
                messages[e.id] = if (r.passed) "Test done." else "The test didn't pass: ${r.note}"
                version.value++
            }
        }
    }

    /** LM-1/LM-4 phone test 4: stops the running model (the row then offers Start again). */
    private fun stopModel(e: ModelEntry) {
        busy[e.id] = true
        thread(name = "models-stop") {
            LocalServer.stop()
            ui {
                busy.remove(e.id)
                runningId.value = LocalServer.running?.entryId
                messages[e.id] = "Stopped."
                if (tryOpen.value == e.id) tryOpen.value = null
                version.value++
            }
        }
    }

    /** LM-2 phone test 4: deletes after the user said yes; a running model is stopped first. */
    private fun delete(e: ModelEntry) {
        busy[e.id] = true
        thread(name = "models-delete") {
            if (LocalServer.running?.entryId == e.id) LocalServer.stop()
            val ok = cat.downloader.delete(e)
            val left = PhoneInfo.freeDisk(cat.root)
            ui {
                busy.remove(e.id)
                runningId.value = LocalServer.running?.entryId
                if (tryOpen.value == e.id) tryOpen.value = null
                if (ok) messages.remove(e.id) else messages[e.id] = "Some files couldn't be deleted. Try again."
                free.value = left
                version.value++
            }
        }
    }

    /** LM-5 "Try it": one question to the running model; the answer shows as it's written. */
    private fun ask(e: ModelEntry) {
        val q = tryQuestion.value.trim()
        if (q.isEmpty() || tryBusy.value) return
        tryBusy.value = true
        tryQuestion.value = "" // phone test 5: the box empties after Send; the answer stays shown
        tryAnswer.value = ""
        tryLine.value = "Waiting for the first word…"
        thread(name = "models-try") {
            val r = LocalServer.ask(q) { soFar -> ui { tryAnswer.value = soFar } }
            ui {
                tryBusy.value = false
                if (r.error != null) {
                    tryLine.value = r.error
                } else {
                    tryAnswer.value = r.text
                    tryLine.value = r.line // LM-5 phone test 5: no "0.0 words a second" for a one-word answer
                }
            }
        }
    }

    private fun shareWithAgents() {
        val r = LocalServer.running ?: return
        thread(name = "models-share") {
            val msg = try {
                // phone test 7: the same service Maya now saves by itself at every start (with that start's key)
                val name = entries.firstOrNull { it.id == r.entryId }?.name ?: r.entryId
                LocalEngine.publishPhoneModel(
                    applicationContext, r.entryId, name, r.baseUrl, r.apiKey,
                    r.context,
                )
                "Agents can now pick \"${PhoneModelProvider.NAME}\". It works while the model is running."
            } catch (x: Exception) {
                "Couldn't add it: ${x.message}"
            }
            ui { messages[r.entryId] = msg }
        }
    }

    private fun testServer() {
        serverBusy.value = true
        val url = serverUrl.value
        val key = serverKey.value
        thread(name = "models-outside") {
            val r = OutsideServer.test(url, key)
            ui { serverResult.value = r; serverBusy.value = false }
        }
    }

    private fun addServer(ok: OutsideServer.Result.Ok) {
        thread(name = "models-outside-add") {
            val msg = try {
                val host = android.net.Uri.parse(ok.baseUrl).host ?: "server"
                LocalEngine.saveService(applicationContext, LocalEngine.newServiceId("My server $host"), "My server ($host)",
                    ok.baseUrl, serverKey.value)
                null
            } catch (x: Exception) {
                x.message ?: "error"
            }
            ui {
                serverResult.value = if (msg == null) OutsideServer.Result.Failed("Added. Agents can pick it now.")
                else OutsideServer.Result.Failed("Couldn't add it: $msg")
            }
        }
    }

    @Composable
    private fun Screen() {
        @Suppress("UNUSED_VARIABLE") val v = version.value // re-read files after a change
        Column(
            Modifier.fillMaxSize().background(MayaColors.Ground).safeDrawingPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row {
                TextButton(onClick = { finish() }) { Text("Back") }
            }
            Text("Models for this phone", style = MaterialTheme.typography.headlineSmall, color = MayaColors.Ink)
            Text(ModelText.phoneLine(ram), style = MaterialTheme.typography.bodyMedium, color = MayaColors.Quiet)
            // LM-1/LM-4 phone-test fix: where models run, said for this phone's own chip (no NPU promise on MediaTek)
            Text(ChipInfo.runsOnLine(chip), style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            // LM-2 phone-test fix: free space from StatFs on the app's files folder (it showed "0 B free" before)
            Text(ModelText.freeLine(free.value), style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            if (!online.value) {
                Text("Offline: showing Maya's own list. Connect to see more models.", color = MayaColors.AmberText,
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tab("Chat models", !voiceTab.value) { voiceTab.value = false }
                Tab("Voice models", voiceTab.value) { voiceTab.value = true }
            }
            if (loading.value) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            val kind = if (voiceTab.value) Kind.VOICE else Kind.LLM
            val t = tiers(entries.filter { it.kind == kind }, ram)
            Section("Recommended for this phone", t.recommended)
            Section("May work (may be tight on memory)", t.mayWork)
            SwitchRow(title = "Show models too big for this phone", checked = showAll.value,
                onCheckedChange = { showAll.value = it })
            if (showAll.value) Section("Too big for this phone", t.hidden)
            if (!voiceTab.value) OutsideServerCard()
            TextButton(onClick = { load(refresh = true) }) { Text("Check for new models") }
            // LM-1 phone-test fix: the older list (where models run, thinking, models downloaded before) only here
            TextButton(onClick = { LegacyBridge.openOnPhoneModels(this@ModelsActivity) }) {
                Text("Advanced: where models run and older downloads")
            }
            Spacer(Modifier.height(24.dp))
        }
        confirm.value?.let { ConfirmDialog(it) }
        confirmDelete.value?.let { DeleteDialog(it) }
    }

    @Composable
    private fun Tab(label: String, selected: Boolean, onClick: () -> Unit) {
        if (selected) Button(onClick = onClick, shape = MayaShapes.Pill) { Text(label) }
        else OutlinedButton(onClick = onClick, shape = MayaShapes.Pill) { Text(label) }
    }

    @Composable
    private fun Section(title: String, list: List<ModelEntry>) {
        if (list.isEmpty()) return
        Text(title, style = MaterialTheme.typography.titleMedium, color = MayaColors.Ink)
        list.forEach { Card(it) }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Card(e: ModelEntry) {
        // LM-2 phone test 4: read here so the row itself redraws after a delete or download (it showed Delete still)
        @Suppress("UNUSED_VARIABLE") val v = version.value
        val d = cat.downloader
        val have = d.isDownloaded(e)
        val p = progress[e.id]
        Column(
            Modifier.fillMaxWidth().clip(MayaShapes.Card).background(MayaColors.Surface)
                .border(1.dp, MayaColors.Border, MayaShapes.Card).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(e.name, style = MaterialTheme.typography.titleMedium, color = MayaColors.Ink)
            Text(ModelText.sizeLine(e), style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            if (e.note.isNotEmpty()) Text(e.note, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            ModelText.engineNote(e)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MayaColors.AmberText) }
            cat.tests.badge(e.id, ram)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MayaColors.Teal) }
            if (e.license.isNotEmpty()) Text("Licence: ${e.license}", style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            val isRunning = runningId.value == e.id
            if (isRunning) {
                // LM-3, phone test 8: the context it runs with, on its row
                val ctx = LocalServer.running?.takeIf { it.entryId == e.id }?.context ?: 0
                Text("Running on this phone" + (if (ctx > 0) " · " + LocalServerArgs.contextLine(ctx) else ""),
                    style = MaterialTheme.typography.labelLarge, color = MayaColors.Teal)
            }
            if (p != null) {
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { cancels[e.id]?.set(true) }, contentPadding = RowPadding) { OneLine("Stop download") }
            } else if (!have) {
                Button(onClick = { confirm.value = e }, shape = MayaShapes.Pill, contentPadding = RowPadding,
                    modifier = Modifier.widthIn(min = 96.dp)) { OneLine("Download") }
            } else if (busy[e.id] == true) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val canRun = e.kind == Kind.LLM && e.runtime in RUNNABLE_NOW
                // LM-4 phone test 4: two short rows, so Stop is never pushed off a narrow screen.
                // UX-6 phone test 5: a button that doesn't fit moves to the next line; its label never wraps.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (canRun && isRunning) {
                        Button(onClick = { stopModel(e) }, shape = MayaShapes.Pill, contentPadding = RowPadding,
                            modifier = Modifier.widthIn(min = 72.dp)) { OneLine("Stop") }
                        OutlinedButton(onClick = {
                            // phone test 5: each model's box starts empty (it kept text typed for another model)
                            if (tryOpen.value == e.id) tryOpen.value = null else tryOpen.value = e.id
                            tryQuestion.value = ""; tryAnswer.value = ""; tryLine.value = ""
                        }, contentPadding = RowPadding) { OneLine(if (tryOpen.value == e.id) "Close" else "Try it") }
                    } else if (canRun) {
                        Button(onClick = { start(e) }, shape = MayaShapes.Pill, contentPadding = RowPadding,
                            modifier = Modifier.widthIn(min = 72.dp)) { OneLine("Start") }
                    }
                    TextButton(onClick = { confirmDelete.value = e }, contentPadding = RowPadding,
                        modifier = Modifier.widthIn(min = 72.dp)) { OneLine("Delete") }
                }
                if (canRun && isRunning) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { benchmark(e) }, contentPadding = RowPadding) { OneLine("Test speed") }
                    OutlinedButton(onClick = { shareWithAgents() }, contentPadding = RowPadding) { OneLine("Use with agents") }
                }
                if (canRun && isRunning && tryOpen.value == e.id) TryBox(e)
            }
            messages[e.id]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MayaColors.Ink) }
        }
    }

    /** UX-6 phone test 5: a button label on one line ("Delet / e" wrapped on a 720-px screen). */
    @Composable
    private fun OneLine(label: String) {
        Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }

    /** LM-5 phone test 5: [MiniMarkdown] marks turned into styled text. */
    private fun markdown(md: String): AnnotatedString {
        val r = MiniMarkdown.render(md)
        val b = AnnotatedString.Builder(r.text)
        for (sp in r.spans) {
            val style = when (sp.style) {
                MiniMarkdown.Style.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                MiniMarkdown.Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                MiniMarkdown.Style.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = MayaColors.Border)
            }
            b.addStyle(style, sp.start, sp.end)
        }
        return b.toAnnotatedString()
    }

    /** LM-5 "Try it": ask the running model one question and see its answer and speed. */
    @Composable
    private fun TryBox(e: ModelEntry) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = tryQuestion.value, onValueChange = { tryQuestion.value = it },
                label = { Text("Ask it something") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
            Button(onClick = { ask(e) }, enabled = !tryBusy.value && tryQuestion.value.isNotBlank(), shape = MayaShapes.Pill,
                contentPadding = RowPadding, modifier = Modifier.widthIn(min = 96.dp)) {
                OneLine(if (tryBusy.value) "Answering…" else "Send")
            }
            if (tryAnswer.value.isNotEmpty()) {
                // LM-5 phone test 5: bold, lists and code shown as such, not as raw stars and backticks
                Text(markdown(tryAnswer.value), style = MaterialTheme.typography.bodyMedium, color = MayaColors.Ink)
            }
            if (tryLine.value.isNotEmpty()) {
                Text(tryLine.value, style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            }
        }
    }

    /** LM-2 phone test 4: delete only after a yes, saying what it frees; a running model is stopped first. */
    @Composable
    private fun DeleteDialog(e: ModelEntry) {
        val bytes = cat.downloader.bytesInFolder(e)
        val note: (@Composable () -> Unit)? =
            if (runningId.value == e.id) ({ Text(ModelText.DELETE_RUNNING_NOTE) }) else null
        AlertDialog(
            onDismissRequest = { confirmDelete.value = null },
            title = { Text(ModelText.deleteQuestion(e.name, bytes)) },
            text = note,
            confirmButton = {
                Button(onClick = { confirmDelete.value = null; delete(e) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete.value = null }) { Text("Cancel") } },
        )
    }

    /** LM-2: size, memory need and fit shown before anything is downloaded. */
    @Composable
    private fun ConfirmDialog(e: ModelEntry) {
        val plan = cat.downloader.plan(e, PhoneInfo.freeDisk(cat.root), ram)
        AlertDialog(
            onDismissRequest = { confirm.value = null },
            title = { Text("Download ${e.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Download: ${ModelText.size(plan.downloadBytes)}")
                    Text("Memory it needs: about ${ModelText.size(plan.memoryNeedBytes)}")
                    Text(ModelText.fitLabel(modelFit(plan.memoryNeedBytes, ram)))
                    if (plan.fit == Fit.MAY_WORK) Text("Close other apps before you use it.")
                    if (!plan.enoughSpace) Text("Not enough free space. Free up ${ModelText.size(plan.downloadBytes + plan.downloadBytes / 10)} first.",
                        color = MayaColors.Danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Text("Use Wi-Fi for big downloads.")
                }
            },
            confirmButton = {
                Button(onClick = { confirm.value = null; download(e) }, enabled = plan.enoughSpace) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { confirm.value = null }) { Text("Not now") } },
        )
    }

    /** LM-6: a server of the user's own (Ollama on a PC, LM Studio, PocketPal) by address, with a Test button. */
    @Composable
    private fun OutsideServerCard() {
        Column(
            Modifier.fillMaxWidth().clip(MayaShapes.Card).background(MayaColors.Surface)
                .border(1.dp, MayaColors.Border, MayaShapes.Card).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Use your own server", style = MaterialTheme.typography.titleMedium, color = MayaColors.Ink)
            Text("A model running on your computer (Ollama, LM Studio) or another app. Type its address, for example 192.168.1.5:11434.",
                style = MaterialTheme.typography.bodySmall, color = MayaColors.Quiet)
            OutlinedTextField(value = serverUrl.value, onValueChange = { serverUrl.value = it; serverResult.value = null },
                label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = serverKey.value, onValueChange = { serverKey.value = it },
                label = { Text("Key (only if it asks for one)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { testServer() }, enabled = !serverBusy.value && serverUrl.value.isNotBlank(), shape = MayaShapes.Pill) {
                    Text(if (serverBusy.value) "Testing…" else "Test")
                }
                val r = serverResult.value
                if (r is OutsideServer.Result.Ok) OutlinedButton(onClick = { addServer(r) }) { Text("Add to Maya") }
            }
            when (val r = serverResult.value) {
                is OutsideServer.Result.Ok -> Text("It works. Models: " + r.models.take(5).joinToString(", ") +
                    (if (r.models.size > 5) " and ${r.models.size - 5} more" else ""), color = MayaColors.Teal,
                    style = MaterialTheme.typography.bodySmall)
                is OutsideServer.Result.Failed -> Text(r.message, color = MayaColors.Ink, style = MaterialTheme.typography.bodySmall)
                null -> {}
            }
        }
    }
}
