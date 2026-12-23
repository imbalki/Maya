# CLAUDE.md: Maya handover

Read this whole file before any work. It replaces the earlier cloud build thread.

## 1. Who you work for and how
The owner (RB) is a **non-technical founder**. You are their CTO, not a typist.

- **Before building any feature:** give 2-3 options (how each works, cost, effort, risk), raise the questions RB hasn't thought of (who owns accounts and keys, limits, scale), and recommend the easiest path. Build only after RB picks.
- **Key design decisions wait for RB's yes.** When RB asks you to advise, advise only.
- **Never re-ask a settled question.** Everything in sections 3-5 is settled.
- **Stop and name the root cause** when the same failure shows up in 2 test rounds. Earlier, about 25 rounds went into symptom patches on the wrong design (section 6). Don't repeat that.
- **Before any paid phone test run,** send RB a short plan: what changed, which tests, how many runs, expected result. Run only after RB says yes.
- **Open source only,** nothing that needs a subscription.
- **Plain English** in everything RB reads: short, with the answer first and no jargon.
- Use parallel agents when work splits cleanly.
- Never put keys, tokens, passwords or RB's email address in code, commits, logs or this file. **The repo is public.**

## 2. Repo plan (decided)
- **Repo:** imbalki/Maya (public). Work happens on **`buddy-base`**.
- **`screens-wip`** (off buddy-base) holds the half-built screens. Finish them there, then merge into buddy-base.
- Once Maya works on buddy-base and RB approves: rename the old `main` to an archive branch (e.g. `archive/maya-v1`) and make buddy-base the new `main`. **Don't do this swap until RB says yes.**
- Leave `main`, `next-build` and the other old branches untouched. They hold the old Maya (custom LiteAgent), kept for reference only.
- **CI:** GitHub Actions builds the APK (artifact `maya-debug-apk`) with a stable debug keystore. applicationId `app.maya`.

## 3. What Maya is
**Maya = upstream Buddy + approved extras. Nothing of Buddy gets rebuilt.**

- **Buddy:** ghorbelhamdi/buddy-android, Apache-2.0, Java. Imported at upstream commit cba0dd1 with full history (see docs/UPSTREAM.md). Keep LICENSE/NOTICE. Merge upstream updates as they come, which is why Maya's changes sit *beside* Buddy's code (override resource files, new classes) instead of editing it.
- **One phone-task path:** Buddy's own agent/harness (OpenCode in Alpine/proot) plus Buddy's MCP phone tools (127.0.0.1:8765). No second "quick helper" loop, ever.
- **Default brain:** OpenCode on the user's own OpenRouter key; RB tests with DeepSeek V4.1 Flash. Other harnesses (Codex, Claude Code, pi, Hermes, Antigravity) stay optional, behind Advanced.
- Maya uses only the model the user selected, everywhere.
- Later Maya merges into RB's EQO assistant app.

### Approved extras already on buddy-base (CI run 51350316232, head d863ad4)
- Renamed to Maya; Birdie icon.
- OpenCode + OpenRouter as the default setup.
- Per-contact approval cards for call/SMS/WhatsApp/mail: **This time / Always / Never**, saved per contact.
- "Fewer checks while testing" switch.
- Call-safety fix.
- `attach_picture` tool (Gallery picture onto a new email).
- docs/MAYA-STATUS.md.

### Mika
Mika's parts (hidden background screen, direct call/SMS) are **held** until a test shows Buddy has a gap they fill. Background mode would only be for Android 13+.

### Safety guards (RB's rule for testing)
Only these stay on: no deleting code or apps, no payments, and no call/SMS/WhatsApp/mail to any contact without RB's approval for that contact (the per-contact card). After tests pass, give RB a plain list of the open safety risks so they choose the final controls.

## 4. Screens for non-technical users (approved, half built)
RB finds Buddy's screens intimidating. The approved review is the Claude Doc **https://claude.ai/artifact/4NeEoPBaHYUiThPCDfMhiF** ("Maya: Buddy screens for non-technical users"). Mockup: https://claude.ai/artifact/8XuB1ALmgG9q2As7N84iLA. Design doc: https://claude.ai/artifact/QekJox2zpGUWbWX8BKQi7z.

**Chosen:** Home option B, Settings option B, model picker option B, approvals option A (Buddy's per-app levels kept under Advanced). Keep Buddy's question card as is.

**Four decisions already made (don't re-ask):**
1. One **Advanced** switch (Prefs key `maya_advanced`, default off) plus feature toggles. Off hides developer parts: harness chip, terminal, Sessions, Teams, MCP/SSH/Remote, live-talk second mic, per-app Trust/Hard/Smart levels.
2. The model chip reads **"Maya's brain"**, not the model id, and opens the model picker.
3. OpenCode on the user's OpenRouter key is the default.
4. Theme follows the phone.

**Work items:**
- **Words:** tool calls → "What Maya is doing"; Steps → "What Maya did"; model → "Maya's brain"; MCP → "Connected apps"; Skills → "Things Maya knows how to do"; Linux → "Maya's workspace"; accessibility → "Let Maya see and tap"; failed → "Couldn't finish"; app names not package names; site names not full links. Put these in override string files, plus Hindi where Buddy has it.
- **Plain Steps:** one human sentence per step, raw notes behind "Details", no timers unless Advanced, a "Couldn't finish" card with Try again.
- **Approvals:** fixed rules (send, call, pay and delete always ask); Always needs a second tap; a "Saved choices" screen with Remove.
- **Settings front page:** Maya's brain, Voice, Saved choices, Show me how, Extra features, Fewer checks, Advanced, About, and an "Advanced settings" row opening Buddy's full settings.
- **Home:** greeting, 3-5 suggestion chips (a tap fills the box and does NOT send), running-task card, "Ask Maya…". Tabs: Home · Tasks · Settings.
- **First run:** Meet Maya → Connect Maya's brain (OpenRouter key, then model) → Let Maya see and tap → Keep it running → first task. Drop "Choose your agent" and "How much should it ask". Install OpenCode in the background, Wi-Fi only by default.
- **Model picker:** live OpenRouter list with full name, 2-line bio, price per million tokens plus "about ₹X per task", context size and release date. Tabs: Recommended / Free / Cheap / Sees pictures / All, plus search.
- **Bubble:** a visible Stop. Maya's browser starts collapsed.
- **Later:** Tamil text and a large-text check.

**Where `screens-wip` stands (commit e615fbb, does NOT compile yet):**
- Done: `ApprovalRules.java` (fixed rules, Always double-tap wired into the contact card in Tools.java); `MayaSettings.java` (Advanced key, feature rows); approvals bar and per-app levels hidden unless Advanced; Settings nav points to `MayaSettingsActivity`; `strings_maya_settings.xml`; `PlainWords.java` (step sentences, app and site names).
- Missing: `MayaSettingsActivity` and `SavedChoicesActivity` classes (already in the manifest); JVM tests; word overrides (`strings_maya.xml`); plain Steps UI; Advanced hiding for the other parts; Home; first run; model picker; bubble Stop; browser collapse.

## 5. Test results on buddy-base: run 31 (Dec 23, stopped by RB at test 5)
Setup: OpenCode 2.6.6 + DeepSeek V4.1 Flash via OpenRouter, Fewer checks on.

| # | Test | Result | Cause |
|---|---|---|---|
| 1 | SMS to big friend | Pass, ~87 s | **Add-on bug:** no contact card. The send button still read "record a voice message", so Maya didn't see a send |
| 2 | WhatsApp to big friend | Pass, ~86 s | **Add-on bug:** card said "can't tell who it goes to" and offered no Always; the WhatsApp chat title isn't read as the contact |
| 3 | Keep note | Pass, 18 min / 70 steps | **Buddy limit:** Keep reported "Empty note" after typing, so the agent kept checking again |
| 4 | Gmail send-first + screenshot to WhatsApp/Keep | Fail at 30-min cap | **Buddy limit:** the screenshot tool shows the picture to the model but saves no file to crop or share |
| 5 | Gmail share-first | Stopped | Same as test 4 |

**Also found:**
- RB's old Always rules don't carry over to this build (it uses a new file).
- The first-time card for an app offers only Hard or Trust, both saved for good, with no "this time only" answer.
- Settings footer reads "maya" in lower case.
- Calls 8→8. 0 crashes. Peak memory ~377 MB.

**Fix first:** the 2 add-on bugs, carrying over old rules, a "this time only" answer, and a screenshot tool that saves a real file (Maya extra) so a picture can be shared or attached.

## 6. Don't build again (lessons from ~30 rounds, Dec 20-23)
- **Own agent loop (LiteAgent/QuickRoute)** beside Buddy's harness: root cause of rounds 10-30. It had short memory, no checklist and no screenshots; Buddy's path already works.
- **Word/regex rules to split tasks into steps:** brittle, and Android's ICU regex broke on `}`. Let the model plan.
- **Separate step-planner model call:** the answer got cut at a token cap and the fallback misbehaved. The harness already plans.
- **Per-app "return to where I was" recipes** (Gmail Drafts, Recents): endless edge cases. Prefer finishing work in one app before leaving.
- **Rewriting Buddy's screens:** add Maya screens beside them, or upstream merges get hard.
- **Treating the 4 GB Narzo as the target:** it's a test phone only. Slowness there isn't a reason to change design.
- **Symptom patches between test rounds:** find the root cause first (section 1).
- **Assuming a model can't see pictures:** check the model's input types on OpenRouter first. DeepSeek V4.1 Flash does take images.

## 7. Test setup
- **Phone:** realme Narzo 20 (RMX2193), Android 11, 4 GB RAM, test-only, no banking apps. Don't unlock the bootloader.
- **PC:** Windows. adb at `%USERPROFILE%\rea-tools\platform-tools\adb.exe` (not on PATH). Wireless ADB, USB as fallback.
- **Test contact:** "big friend" (calls, SMS, WhatsApp). Never message anyone else, never 0000. Use RB's own mail address only, and only when RB gives it.
- **Results** go in `%USERPROFILE%\Claude\maya-tests\<date>\runN\`. Earlier runs' notes.txt files hold the exact 17-test list (SMS, WhatsApp, Keep note, Gmail with screenshot shared to WhatsApp and Keep, Gallery picture mail, 10 wordings of a mail task, 2 leave-and-come-back tests).
- **Each run:** clean setup, read the task text back before sending, mask emails and keys in saved logs, discard leftover drafts unsent, check calls/SMS counts before and after, 0 FATAL/ANR, peak memory.
- **Limits:** no installs from unknown sources (Play Store only), no purchases, no typing RB's passwords or keys.

## 8. Parked (don't start without RB)
- **Tool sign-ins:** per-user personal Composio sign-in on the phone (Google), after tests pass. Check Composio's commercial terms before launch.
- **Widgets:** Maya's own model writes a widget on request and Maya runs it; nothing prebuilt (settled).
- **Voice:** v2 (on-phone voice options).
- **Later:** parallel browser tiles, Teams, shared Skills, remote/cloud agents, "Hey Maya".
- Shopping flow (ask variant first, then store by store with links and prices) and the "Planner model" setting are in the design doc; re-check them against Buddy before building.
