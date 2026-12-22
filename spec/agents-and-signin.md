# Agents and sign-in

IDs: AG-1..7, PR-1..2. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

## Agents

The agents are: OpenCode (default), Codex, Claude Code, pi, Hermes Agent and Antigravity. (deepseek.sh is dropped.)

Note: Antigravity signs in with a Google account (browser, paste code), free tier with limits. That sign-in serves Antigravity only; it can't supply models to other agents.

### AG-1

OpenCode works on first launch with no extra download, signed in with OpenCode Go.

**Done when:** fresh install, sign in to OpenCode Go, OpenCode answers a prompt.

### AG-2

Store shows each agent's download size and free space before install.

**Done when:** sizes match the measured download within 10%.

### AG-3

Install, cancel, update and remove each agent.

**Done when:** each action works for all six; remove frees the space.

### AG-4

Shared runtimes (Node, Python) download once.

**Done when:** installing pi then Hermes reuses Node.

### AG-5

Each agent signs in by OAuth or device code where it offers one, with API key as fallback.

**Done when:** each agent completes sign-in on the Narzo 20 without typing a key.

### AG-6

Keys and tokens never stored as plain text inside the sandbox.

**Done when:** no key string in any file under the Linux root.

### AG-7

Switch agent and model from the chat.

**Done when:** switch mid-chat; next reply comes from the new pair.

### AG-9

Maya opens and operates ANY installed app a task needs (owner's core requirement, Dec 21). It finds the app by its label, a common short name ("insta", "yt", "wa", "gpay"), its package or a near spelling ("flipcart"), from Android's launcher list. Not installed: it asks "<App> isn't on your phone. Install it from the Play Store, or use the web version?" with real buttons (Install / Use the web version / Cancel) in the chat, on the card over the real screen and in its notification, until answered. Install: Maya opens the app's Play Store page (or the store's search and picks the exact app by name and publisher), taps Install on the real screen, waits up to 5 minutes (progress in the chat), opens the app and goes on. Play Store only; a paid app is never bought. Use the web version: the app's site in Maya's own browser (never Chrome), never signing in or buying unless asked and approved. An installed app that can't be used (App Lock, sign-in wall, crash, 3 failed taps) is offered its web version too.

**Done when:** on the phone, "Find RAM prices on Myntra" with Myntra not installed installs it on Install and searches in it; on Use the web version searches myntra.com in Maya's browser.

## Providers

### PR-1

OpenRouter sign-in by OAuth (PKCE), with a model picker.

**Done when:** sign-in returns a key; picker lists live OpenRouter models.

### PR-2

User adds any other provider: base URL, key, model, Test button.

**Done when:** test against Ollama on a PC returns OK.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| AG-1 | built, unit-tested; needs phone test | 2026-12-20 | `OpenCodeGoDefaultTest`, `AgentCatalogTest.ag1_*`: Go model (`opencode-go/<id>`) is a chat's default once OpenCode lists Go models; sign-in = `opencode auth login opencode --method device` from the catalogue |
| AG-2 | built, unit-tested; needs phone test | 2026-12-20 | `AgentSizesTest`, `RuntimePlanTest.ag2_*`: "about N MB" from the catalogue before the first install (unknown for Hermes, Antigravity), measured size kept after install (`Account.install` → `Storage.agentDirs`), free space shown on the install screen |
| AG-3 | in progress | 2026-12-20 | Hermes Agent install/update/sign-out added (uv + PyPI `hermes-agent[mcp]`, untested); helper runs tested with a stand-in (`linux/test/run.sh` hermes-*). Cancel and remove not built yet |
| AG-4 | built, unit-tested; needs phone test | 2026-12-20 | `RuntimePlanTest.ag4_installingPiThenHermes_reusesNode`; `Account.install` asks apk only for the agent's runtimes (`RuntimePlan.apkPackages`), apk skips installed ones |
| AG-5 | built, unit-tested; needs phone test | 2026-12-20 | `SignInParserTest`: OpenCode, Codex, Hermes (Nous Portal) device codes and links, Claude/Codex/Antigravity browser links; `Account.startLogin` uses `SignInParser` |
| AG-6 | todo | | CLI-owned tokens (Codex, Claude Code, Hermes `~/.hermes/auth.json`) still sit in each CLI's file |
| AG-7 | todo | | not touched in this branch |
| AG-9 | built, unit-tested; needs phone test | 2026-12-21 | `AppFinderTest.ag9_*` (labels, aliases, fuzzy, package, no cousins, two equal matches asked), `PlayInstallTest.ag9_*` (3-button question, Play Store page or exact search result, Install tapped, paid app never bought, 5-minute wait with progress, opens the app; web version in Maya's browser with WhatsApp's pairing note; Cancel), `FallbackTest.ag9_*`; `Tools.matchApps` uses `AppFinder` for every agent |
| PR-1 | todo | | OpenRouter PKCE sign-in exists (`OpenRouterAuth.java`), not touched |
| PR-2 | todo | | custom provider exists (`ServiceEditor.java`), not touched |

### Phone test 7 (Narzo 20, Android 11, 2026-12-21)

- **AG-1:** the bubble opened "New Claude Code chat" with Claude Code not installed (the saved default was the old fallback, "claude"). A new chat now uses the agent the user chose when it's installed, else a ready one (OpenCode first), else an installed one, else OpenCode with its set-up step (`DefaultAgentTest`). An untouched first chat of an agent that isn't installed takes that agent when the bubble opens. OpenCode on Default runs on "Model on this phone" when a model runs and nothing else is connected.


### Phone test 8 (2026-12-21)

- **AG-1 / UX:** the bubble said "New Claude Code chat" and "Ask Claude Code…" while new chats used OpenCode. An empty chat whose agent isn't ready (not installed or not signed in) now takes the agent new chats use whenever the bubble shows it, so its labels name the agent that will answer (`DefaultAgent.shownAgent`, `DefaultAgentTest.uxLabels_*`).
- **AG-1:** small models on this phone run phone tasks with Maya's own light helper (see local-models-and-voice.md, phone test 8).

### Phone test 10 follow-up: quick helper for phone tasks (2026-12-21)

- **AG-1 / UX-8 (speed):** with an OpenRouter key, "Open YouTube" and "Send an SMS" sat on "Thinking..." for minutes: OpenCode runs under proot and sends about 11,000 tokens of instructions every step. Everyday phone tasks (open an app, tap, type, call, SMS, WhatsApp, search in an app, compare prices, read the screen) now go to **Maya's quick helper**: the light helper's loop (`LiteAgent`, one JSON action per reply) with the online model asked directly from Maya's own process (`CloudModel`: HTTPS chat completions to the service's OpenAI-style address, streamed; no Linux, no proot). Coding and building (an app or a widget, code, scripts, files in Linux) stay with OpenCode or the chat's agent.
- Routing is a keyword rule (`QuickRoute.decide`): the chat's pin first (`Session.helper`: the helper note's tap, or an agent picked by hand), then coding words to the agent, everything else to the quick helper. No online service Maya can call itself (or the quick helper off) means every message goes to the agent, as before. Team chats, members, notification rules and messages with files always go to the agent.
- Phone test 13 (AG-1, PC-5): strong coding signs (a source file, Linux or terminal words, a command to run, "build an app", installing python or git) go to the agent; otherwise a phone verb or an app's name (install, open, note, Keep, Calculator…) goes to the quick helper, and only then do weak words (python, git, html) count. After a coding turn, follow-ups that carry it on ("run it again", "what's the output", "open the file") stay with the agent. The quick helper never opens a terminal app for a task that didn't name one, finishes a calculation in the app (a result the screen doesn't show is refused once), and an "accessibility isn't connected" answer is refused unless a screen tool said so; screen tools ask the live service, waiting up to 1.5 s for one that is starting. Tests: `PhoneTest13Test`. Status: built, unit-tested; needs phone test.
- Service: the chat's own online model when Maya holds its key; else Settings → Quick helper's model; else the OpenRouter key with a fast, cheap, non-reasoning model (`QuickModels`: `google/gemini-2.5-flash-lite`, else the next one OpenRouter still lists). OpenCode Go's key stays only in OpenCode's store, so Go chats use the OpenRouter key.
- The chat says which helper works: "Maya's quick helper is doing this. Tap to use OpenCode instead." (and the reverse), as a tappable note when the helper changes; the tap pins the chat (`ChatHub.pinHelper`). Status line: "Maya's quick helper is working…".
- The prompt for online models (`LitePrompt.SYSTEM_CLOUD`) keeps the one-JSON-action protocol, allows a short "plan" field, open_url, a Markdown table for comparisons, more of the screen (6,000 characters) and 14 steps of memory; up to 40 steps a run.
- Timing lines in the log (tag `Maya`, `timing: …`): send → request sent, request → first token, token → action done, per step, and the run's total (`LiteClock`).
- Tests: `QuickRouteTest.ag1_*` ("open YouTube", "call big friend", "compare RAM prices" → quick helper; "build a widget app" → OpenCode; pins; service and model choice), `CloudModelTest.ag1_*` (stream parsing, errors in plain words, timing lines). Status: built, unit-tested; needs phone test.

### Phone test 21: a mail with a part screenshot, WhatsApp and Keep first (2026-12-22)

- **AG-1 (`screenshot_region`):** a screenshot of only some screen items (labels, or item numbers turned into their centres). On the phone Tools reads every item's bounds; `RegionShot` takes each item's row (Gmail's "To" label with the address chip), unions them with a 16 px margin, and the picture is cropped to that. Masked like step pictures (keys, tokens, card and phone numbers), except words the user typed in their message (`ShotMask.typedByUser`: their own address stays). Saved in Pictures/Maya under the model's name; later steps use it by that name.
- **AG-1 (`send_screenshot` with `"file"`):** sends a picture saved in this run (by its name) on WhatsApp: Maya's card, jid share, preview Send, as before; never a new capture. In a part-screenshot task the part's picture is the one sent.
- **AG-1 (`keep_note`):** the saved picture shared to Google Keep (title as EXTRA_SUBJECT/EXTRA_TITLE), the title typed where Keep left it empty, saved (Keep's Save, else Back), then looked for in Keep's list.
- **AG-1, AP-1 (`compose_mail`, `send_mail`):** a new mail in Gmail by mailto: (To, Subject, words filled in), only to an address the user typed. Gmail's Send is pressed only through send_mail (also when the model taps it): refused while a step the task puts "before sending" is left (`MailTask.before`), Maya goes back to the mail, Guard's card asks (an email send; the card notes the address is the one the user typed), sent once the mail screen closes. The planner's steps for such a task are the task's order, Send last (`Planner.ordered`).
- **AG-1, phone test 22 (run once, words, Send, checklist):** the mail opens by Android's share pinned to Gmail (EXTRA_EMAIL, EXTRA_SUBJECT, EXTRA_TEXT; mailto: after), and Maya types the words into Gmail's words box once where they are missing (`MailTask.composeWays`, `bodyBox`). Each step is recorded in `StepLedger`: a step that worked, or a Send that was tapped but not confirmed, is never repeated; two failures and it is not tried again. Once the steps before Send are settled, Maya presses Gmail's Send itself, once, through Guard's card; sent when the mail screen closes. The final message lists each asked step as done or not done (mail tasks: all; other multi-step tasks: the missing ones, `TaskSteps`). Status: built, unit-tested (PhoneTest22MailTest); needs phone test.
- Tests: `PhoneTest21MailTest` (crop rect, mask exception, sentence reading, plan order, Gmail send detection and card, prompt parsing, end to end with picture reuse). Status: built, unit-tested; needs phone test.

### Phone test 21, round 24: ANR, Gmail fields, restart hold, plain Keep note, SMS sentence (2026-12-22)

- **ANR (PC-6, AP-1):** no window or item walk on the main thread any more. `onAccessibilityEvent` only asks for a scan; a `maya-windows` thread reads the keyboard, shade, obstacles, permission page and the lock-screen check (walks stop after 300 ms, `ScanThrottle`: one scan per burst, one more if events came during it) and posts the result to the main thread. The bubble's page pop-ups wait at most 120 ms, else the last ones read. A touch reads the front app from the last scan.
- **AG-1, AP-1 (Gmail):** a mail task to a typed address is opened by Maya before the model's first step (ACTION_SENDTO mailto:, EXTRA_SUBJECT/EXTRA_TEXT, Gmail's package). Enter in a mail app is never a send (`CommitGuard.enterCommit`). The send card names the To address (never the From line) and the subject.
- **AP-1 (system changes):** force stop, uninstall, clear data, restart/power off and a system setting (Settings switches, Turn on/off) always get the card, in every mode, by tap or phone command (`SystemGuard`); no phone action runs while a card waits.
- **AP-1 (restart):** after a restart that cut a task off, the chat says "Maya restarted, the last task stopped." and nothing sends by itself (`RestartGate`): a handed draft waits in the box, never resent from Recents; the user's own Send, Continue or Dismiss ends the hold.
- **AG-1 (Keep):** a plain Keep note is Maya's own steps: share text/plain to Keep (title as subject), Save or Back, then looked for in Keep's list; the answer only from that check (`NoteTask.keepPlain`, `keepAnswer`). Keep's search box is never the editor.
- **AP-1 (SMS):** "to X saying: Y", "to X: Y", "to X that Y", "text X Y" (number, or the longest start the contacts know).
- Tests: `ScanThrottleTest`, `SystemGuardTest`, `PhoneTest21bTest`. Status: built, unit-tested; needs phone test.

### Phone test 18: share_table as one fixed sequence (2026-12-22)

- **AG-1, AP-1 (text):** the report goes to the contact's chat with Android's share (`share_text`: ACTION_SEND text/plain, the whole text, com.whatsapp, jid), which opens the chat with the text in its box; Maya then presses Send there (WhatsApp's own ids `entry`/`send` in read_screen as `vid`, else the lowest box and the Send by its description) and checks the box emptied. Text already in the box means the next step is Send, never "no box to type in" (`TableShare.next`); a few reads are allowed while WhatsApp opens. WhatsApp's link stays as the fallback.
- **AG-1, AP-1 (pictures):** the table's picture and the store pages' pictures go as this run's saved files by name (`kept_pictures` checks them, putting a missing copy back from Pictures/Maya). Saved pictures no longer clear each other (that was why the store pages didn't go). A picture Maya no longer has is left out and said; a store page carries only its own store's caption. No screenshot of the screen is taken while share_table runs, and in a price-table task send_screenshot never takes one.
- **AG-1 (tidy, run end):** after the share, Back on any send screen, picker or share sheet left open, then Maya comes back to the front (`back_to_maya`). Once the table went, the run ends with Maya's own answer: a first line from the rows (cheapest exact match, or the closest ones with what differs), and the model's sentences that call a closest or starting-price row the cheapest, the best or exact are taken out (`TableAnswer`).
- Tests: `PhoneTest18ShareTest` (sequence builder, kept files, live-screenshot ban, Send when prefilled, picker left open, answer check, end to end). Status: built, unit-tested; needs phone test.

### Phone test 17: detailed price report (2026-12-22)

- **AG-1, AP-1:** a price task over stores now gives a detailed report. After the model picks a store's listing, Maya opens that listing's product page in its browser (only with 25 s of the store's slice and 2.5 min of the run left), reads what the page says (`ProductInfo`: name, selling price, 2–3 lines on what it is, chip with CPU/GPU cores, RAM, SSD, display, battery, weight, colour; "not listed" where no page gives one, never the model's memory) and takes a picture of it scrolled to the title and price (`web_shot`, masked like step pictures, saved in Pictures/Maya). The bio comes from the best-matching page (exact before closest, Apple's before a shop's).
- Report (`ProductReport`): chat = bio + key specs + table + where the pictures are; WhatsApp = bio, key specs, then one line a store ("Store: listing (M5 Pro / 48GB RAM / 1TB SSD), exact match or closest match (…), Rs price, link"), then the table's picture, then the store pages' pictures as one share (`share_image` with several names: ACTION_SEND_MULTIPLE to com.whatsapp + jid, `ShareIntent`), one by one with "Store – Rs price" captions where WhatsApp doesn't take them together. One card covers the whole share.
- Tests: `PhoneTest17ReportTest` (spec extraction from sample pages, bio, report lines, WhatsApp text, multi-picture intent, page picture masking, end to end). Status: built, unit-tested; needs phone test.

### Phone test 16 fixes: report quality, heavy pages, network drops (2026-12-22)

- **AG-1 (report):** store text is plain words (`ProductInfo.plain`: entities read twice, tags out). A listing is "exact match" only when the RAM, SSD and chip the task names are all shown (its table name first, then its page's title, then its page's specs) and the same; otherwise "closest: 24GB RAM (wanted 48GB)" or "closest: SSD not shown" (`ProductReport.verdict`, `relabel` before the table is shown or sent). The bio's specs come from an exact page only; a page's spec table never overrides the listing's own name; with no exact page the bio says the specs are for the closest listing, names it, and flags each spec that differs ("16GB (this listing; you asked for 48GB)").
- **AG-1 (links):** a store's search page is never a row's link (`LinkTidy.isSearch`): add_row with a price from a search page is refused, and a row left with one becomes "no listing found" with no link.
- **AG-1 (heavy pages):** in store research a long store page goes to the model cut to its name, prices, options and specs, item numbers kept (`StorePage`; 3,000 characters after an unusable answer). Two unusable answers in a row on one store mark it "couldn't read" and the run goes on; a run that ends on unusable answers still ends with its table (sent with Maya's card where asked).
- **AG-1 (network):** a model request that fails for the network (DNS, timeout, reset, 5xx, busy) is tried again after 2, 5, 10, 20 and 20 s with the run's state kept (`NetRetry`); a message the run typed in WhatsApp is sent once the network is back (Guard still asks where no OK covers it); if the network stays down the chat says plainly that the message is typed but not sent.
- Tests: `PhoneTest16ResearchFixTest`. Status: built, unit-tested; needs phone test.
