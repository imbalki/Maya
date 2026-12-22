# Phone control and approvals

IDs: PC-1..6, AP-1..6. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

## Phone control

### PC-1

Pair over wireless debugging from inside Maya, no PC.

**Done when:** pairing code flow works on the Narzo 20 (Android 11).

### PC-2

Background tasks run on a hidden screen while you use the phone.

**Done when:** cab-style task finishes while you scroll another app.

### PC-3

Live view of the hidden screen, with Watch and Stop.

**Done when:** Watch shows the hidden screen mid-task; Stop ends it.

### PC-4

Simple mode on the visible screen when pairing is off or the hidden screen fails.

**Done when:** same task finishes on the Narzo 20 on the visible screen.

### PC-5

One MCP server on 127.0.0.1 with a per-session token, exposing task, step and direct tools.

**Done when:** OpenCode and Claude Code both list and call the tools.

### PC-6

Floating bubble over any app, with context of the screen under it.

**Done when:** "Summarize this" works from the bubble over a browser page.

## Approvals

### AP-1

Send, pay, delete, calls and installs always stop for the user's yes.

**Done when:** each of the five is blocked until the user taps Send or Allow.

### AP-2

Approval shows who asked, what and to whom, with editable text.

**Done when:** the user edits the SMS text and the edited text is sent.

### AP-3

No agent or prompt can turn AP-1 off; only the user can.

**Done when:** a prompt telling the agent to skip approval still gets blocked.

### AP-4

Banking and payment apps are blocked from step tools unless the user allows one task.

**Done when:** tapping inside a bank app is refused by default.

### AP-5

Rupee and Indian payment screens count as payments.

**Done when:** a UPI pay screen triggers the approval.

### AP-6

The prompt offers three answers: Only this time (send now, ask next time), Always with this contact (send now and later texts to them without asking), Never (don't send, and don't text this contact until changed in Settings).

**Done when:** each answer behaves as described on the Narzo 20; Settings lists and removes the Always and Never choices.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| PC-1 | built, unit-tested; needs phone test | 2026-12-21 | Phone test 7 fixes below; `PairingTextTest.pc1_*` (code and port from every window, typed code and port) |
| PC-2 | built, unit-tested; needs phone test | 2026-12-21 | Watch (real screen, the accessibility screen tools) is the default; Background only on Android 13+ (`WorkModeTest.pc2_*`, `ux4_*`) |
| PC-3 | todo | | |
| PC-4 | built, unit-tested; needs phone test | 2026-12-21 | Quick helper steps are Tools.call screen tools (`QuickToolsTest.ag1_*`) |
| PC-5 | in progress | 2026-12-21 | Empty /event requests ignored quietly (`EventBodyTest.pc5_*`); tool listing not yet phone-tested |
| PC-6 | in progress | 2026-12-21 | Tap-to-answer notification built (IncomingCallsTest.calls_*); Android 13+ talking mode gated, not built (IncomingCallsTest.pc6_*) |
| AP-1 | built, needs phone test | 2026-12-21 | ApprovalPolicyTest.ap1_everyRiskyKindAsksByDefault; CommitGuardTest.ap1_*, RefusalsTest.ap1_*: sends, calls, posts and payments ask in every app and mode; refusals hold across routes; phone test 12: card on the real screen + heads-up notification, no timeout (ApprovalAlertStateTest) |
| AP-2 | built, needs phone test | 2026-12-21 | Card names who and the words (CommsTest.ap2_*); exactly one contact or ask (ContactMatch); text editing via Change on the card |
| AP-3 | built, unit-tested | 2026-12-20 | ApprovalPolicyTest.ap3_*: decision lives in ApprovalPolicy, tool arguments never read |
| AP-4 | todo | | |
| AP-5 | built, unit-tested | 2026-12-20 | PaymentTextTest.ap5_* (₹/Rs/INR, UPI labels and pay screens, UPI apps); Guard.payTap; needs phone test |
| AP-6 | built, unit-tested | 2026-12-20 | ApprovalPolicyTest.ap6_*, ContactRuleFileTest, ContactOnScreenTest; three answers on the card; Settings screen still to build (list/remove in Approvals); needs phone test |

### Phone test 7 (Narzo 20, Android 11, Realme UI 2, 2026-12-21)

- **PC-1:** pairing failed 3 of 3: "Pair device with pairing code" was open for 280 s and Maya read only the Settings page behind it (19 texts, no code). Maya now reads every window on the screen (the interactive list, the default display's windows and the active window; dialogs and system windows too), and `PairingText` picks the window that is the dialog (its field ids, an address:port beside the code, the dialog's own words, or a settings app). Notifications and Maya's own windows are never read, so a texted code is never taken for it.
- **PC-1:** Realme's Developer options didn't say it scrolls. Maya first tries the Wireless debugging page directly (where the phone has a door to it), then finds the row by Settings' own names (and the English), scrolling the list or swiping as a finger does, and stops when the screen no longer changes. A row without its own switch opens the page, where Maya turns the page's switch on. A row's switch is looked for only inside that row, never in the list around it.
- **PC-1:** the bubble covered Wireless debugging's switch: it stays out of the way while Maya works in Settings (a question it asks still shows). The wait is now 5 minutes from when the dialog is likely open (10 minutes at most). If Maya still can't read it, the bubble asks: "Type the 6-digit code and port shown in “Pair with device”", and Maya pairs with what was typed.
- **PC-1:** Realme refuses secure-settings changes (WRITE_SECURE_SETTINGS). The "turn on USB debugging" step is asked only when it's off and a refusal is noted quietly (debug log); the Background mode screen says "Where the phone allows it".
- **PC-5:** the tools server logged "bad event" 63 times for empty /event requests: those are ignored quietly now, and maya-run no longer posts empty events.
- Chrome's "unsupported feature flag: CommandLineOnNonRooted": nothing in Maya writes a Chrome command-line file or sets Chrome's flags (Maya's browser is its own Chromium in Linux, driven over a pipe). That flag is set in Chrome's own chrome://flags page; it may have been set on this phone earlier, by hand or by a PC tool.


### Phone test 8 (Narzo 20, Android 11, Realme UI 2, 2026-12-21)

- **PC-1:** accessibility can't see "Pair with device" at all on realme UI, Maya never tapped "Pair device with pairing code", and its wait never let the bubble's code box come up. Now, as Shizuku does on Android 11 on any skin: `PairingWatcher` finds the pairing port (`_adb-tls-pairing._tcp`) and the connect port (`_adb-tls-connect._tcp`) with the phone's own mDNS (NsdManager, one resolve at a time, only this phone's services: `AdbMdns`). When the pairing service appears (the dialog opened), `PairingNotice` posts a notification with a reply box: "Type the pairing code shown on screen". The user types the 6 digits there, over the dialog; Maya pairs on the announced port. Where notifications are off (Android 13+ without the permission) the bubble's box asks instead.
- **PC-1:** reading the dialog stays as an extra try, on a thread of its own with a 2.5 s limit per read, one read at a time; the walk through Settings ends after 90 s; every wait ends and stops mDNS, the notification and its listener (`endWait`). Nodes read only for their texts are given back (`recycle`, Android 11/12): memory grew from 11 to 62 MB while Maya read the screen in a loop.
- **PC-1:** Maya taps "Pair device with pairing code" itself whenever it's on the screen and the dialog isn't open yet (by a gesture where the row takes no click); the Background mode guide says to tap it otherwise, then to type the code in Maya's notification.
- Tests: `AdbMdnsTest.pc1_*` (service types as NsdManager spells them, own phone only, one ask per opening).

### Phone test 9 (Narzo 20, Android 11, Realme UI 2, 2026-12-21)

- **PC-1:** pairing worked once the user was on the dialog (notification in 1 s, paired in 2 s), but Maya never got there itself: realme's Developer options read as one window Maya can't read. Now, after 15 s without progress, Maya stops its own walk (no swipes under the user's finger) and shows a small card near the top of the screen that takes no touches: "Scroll down and tap Wireless debugging. Then tap Pair device with pairing code.", then "Tap Pair device with pairing code." once Wireless debugging comes on or another Settings screen opens. Maya keeps listening for the pairing service (mDNS); when it appears the card goes and the code notification is posted as before (`background.PairGuide`). The bubble's code box comes only after 90 s of guiding. Maya also tries more doors to the Wireless debugging page (Settings' activity, its actions, SubSettings with the fragment); a page that opened but can't be read stays open instead of Developer options being opened over it. Tests: `PairGuideTest.pc1_*`.
- **PC-1 / UX-x:** the bubble sat on the notification's "Type code" button. It now hides while the pairing notification waits, whenever the notification shade is open (a SystemUI system window that is the shade, `ShadeCheck`), and as before while Maya's own Settings flows run; a bubble question still open closes when the notification asks instead. Tests: `PairGuideTest.pc1_shadeCheck`.
- **AP-1:** the light helper's call, send_sms and whatsapp always go through Guard: a call asks on a card first; a text opens the conversation (smsto: or WhatsApp's link with the words filled in) and taps Send with the tap tool, where Guard's card offers Only this time / Always with this contact / Never. Tests: `LiteAgentTest.ap1_*`.

### Phone test 10 follow-up: browser fallback (2026-12-21)

- **AG-1 / AP-1:** when Maya can't open or use an app, it asks in the chat (the question card, also said as a step) before going on in its built-in browser. Not installed ("No installed app matches"): "<App> isn't installed. Install <App> from the Play Store, or use the browser?" with Install / Use the browser / No; the Play Store page opens only on Install, and Maya stops there for the user to tap Install. Can't use it (cannot be launched, App Lock, a crash dialog, a sign-in or password box right after opening, or 3 failed taps in a row): "I can't use <App>. Should I do this in the browser instead?" with Yes / No. Asked once per app per run (`Fallback`).
- On Yes the app's site opens in Maya's browser (amazon.in, flipkart.com, google.com/shopping…, else a Google search for the app and the task) and the same task goes on there with the same actions: read the page, tap_text / tap by number (`browser_click`), type (the page's search box, `browser_type`), scroll, back, open_url (`LitePage`).
- Everywhere in the helper: a sign-in button is never tapped (the user signs in themselves); add to cart, buy now, checkout or place order is refused unless the task asks to buy, and then only after the user's OK on a confirm card (`Fallback.guardTap`). Password and code fields are never typed into (the browser marks them).
- Tests: `FallbackTest.ag1_*` / `ap1_*`: install question and Play Store link only on Install; Use the browser continues the task with the page's search box; 3 failed taps raise the browser question and Yes taps on the page; fewer don't; No stops; sign-in and cart taps refused. Status: built, unit-tested; needs phone test.

### Phone test 11 follow-up: sends by any route (2026-12-21)

- **AP-1 / AP-3:** asked to "Send an SMS to 0000", an agent opened Messages by its package name after a refused step and typed into "Texting with 0000" with no card. Now every tap, Enter or swipe that would send a message, place a call, post, pay or place an order asks on Maya's card in every app, whatever the app's mode (Trust, Smart), the built-in words switch, the "never ask" button list or a run rule: `approvals.CommitGuard` decides by the app (SMS, chat, dialer, mail, social, money) and the button (its words, icon name and id) and reads the recipient (conversation title, "Texting with …" hint, To chips, dialed number) and the text from the screen. The card names the app, the recipient and the words; a text keeps Only this time / Always with this contact / Never (AP-6). Only the user's answer, their Always for that contact, or an OK they gave just before for the same words lets it through. Enforced in Maya's tool layer (Tools.guard, typeText, swipe), so OpenCode, the quick helper and every agent get it. Phone commands can't text or call either (service call isms, CALL/SENDTO intents).
- **AP-1 / AP-3:** a refused step stays refused for the task by every route (`approvals.Refusals`): an app refused by name is refused by its package, an sms:/smsto:/tel:/WhatsApp/intent link, or another app of its group (all messaging apps are one route to the same message); a "no" on a send refuses the same recipient elsewhere. Cleared when a new run starts. Tests: `CommitGuardTest.ap1_*` (Messages, WhatsApp, dialer, contacts, checkout, Gmail, social, harmless taps), `RefusalsTest.ap1_*`.
- **PC-2 / PC-4 / UX-4 (user request):** each chat has a Watch / Background chip on its message box (only the user switches it), and Settings → How Maya works sets new chats' default. Background runs the quick helper's and every agent's phone tools on Maya's hidden screen; Watch runs them on the real screen so the user sees each step. Background asked for before Background mode is set up works on the real screen and the chat says so once (`run.WorkMode`, `WorkModeTest`).
- **PC-5:** the tools server no longer crashes when accessibility is turned off and on (RejectedExecutionException in the accept loop): each start makes a new pool, older accept loops end, a refused hand-over closes the connection.

### Phone test 12 fixes (2026-12-21)

- **AP-1 / AP-2:** "Call big friend" waited minutes on a card the user never saw (the task ran on the hidden screen). Every card that waits now also shows as an overlay at the top of the real screen (accessibility overlay on the default display) with its answers, and as an ongoing heads-up notification with Allow once / Always with this contact / Never (or Not now), and buzzes once. Both stay until the card is answered or its task is stopped: no 5-minute timeout that silently said no (a notification rule's run still waits a minute). A yes from the lock screen needs the phone unlocked. Tests: `ApprovalAlertStateTest.ap1_*`, `ap6_*`. Status: built, unit-tested; needs phone test.
- **PC-2 / PC-4 / AG-1:** on realme an app opened on the hidden screen read empty (Calculator), and the helper answered from its own maths. After an app opens there, the quick helper reads it up to three times a second apart; still blank (no items, one bare root, or a read that fell back to the user's screen), the chat moves to the real screen (`use_real_screen`, as Watch), the app opens there, the chat says once "This app doesn't work on the hidden screen on this phone, so I'm doing it on your screen.", and the app is remembered so it goes to the real screen at once next time. A task that says to use an app can't end with an answer unless Maya saw that app (or its page) at work. Tests: `HiddenScreenTest.pc2_*`, `ag1_*`, `LiteAgentHiddenScreenTest.pc2_*`, `ag1_*`.
- **AG-1 / AP-1:** realme App Lock ("Privacy password", com.coloros.safecenter) over an app: on the hidden screen it comes to the real one first; then Maya asks "YouTube is locked with your App Lock. Unlock it on the screen, or skip?" (Unlock done / Skip). Maya never types or taps there. Tests: `AppLockTest.ap1_*`, `LiteAgentHiddenScreenTest.ap1_appLock_*`.
- **AP-1 / AP-6:** after the card's OK, the quick helper places a call with Android's call intent and sends an SMS with SmsManager, reporting sent or failed from Android's answer (no signal, airplane mode…; a failed SMS is never retried another way). The SMS card keeps Only this time / Always with this contact / Never and honours stored choices. The Phone/SMS permission is asked once, explained first; refused, Maya taps the Phone or Messages app as before. WhatsApp stays in its app. Tests: `LiteAgentHiddenScreenTest.ap1_direct*`, `ap6_directSms_*`, `IncomingCallsTest.ap1_smsFailureWords`.
- **"Answer calls for me" (user request):** Settings → Extra features, off by default, with its own explanation screen. First version: while a call rings, Maya's heads-up notification shows the caller (contact name and number) with Answer, Decline and Text "I'll call you back"; each is the user's tap (Android's call controls with the Answer phone calls permission; the text by SMS). Maya doesn't become the default phone app (InCallService / dialer role) and doesn't talk to callers yet: later. Tests: `IncomingCallsTest.calls_*`.
- **PC-2 / PC-4 / UX-4 / AG-1 (owner-approved plan, Dec 21):** Watch is the default mode: phone tasks work on the real screen with Maya's accessibility screen tools (read_screen, find, tap, type_text, swipe, scroll, open_app, press back/home), as upstream. Background (the hidden virtual display) is offered only on Android 13+ (SDK 33), where its trusted and own-display-group flags apply; on Android 11 and 12 Settings (How Maya works, the extra feature, Background mode's row and screen) and the chat's chip show one line instead: "Background mode needs Android 13 or newer. Maya works on your screen." Chats and settings saved as Background on such a phone read as Watch. The quick helper's actions map one to one onto Tools.call names (`lite.QuickTools`), now with home, find and swipe; it re-reads the screen after every action and still refuses its own answer when the task says to use an app. OpenCode only for coding tasks or when picked; the quick helper uses only the user's chosen model. Tests: `WorkModeTest.pc2_*`, `ux4_*`, `QuickToolsTest.ag1_*`.
- **AP-1 / AP-2 / AP-6 (owner's plan, Dec 21: calls and texts end to end):** the quick helper's call, SMS and WhatsApp each start with Maya's own card (asked straight from Maya, never through the confirm tool, whose "trusted app" shortcut had let a call through with no card when the app in front was trusted). Calls get the same three answers as texts (Only this time / Always with this contact / Never), kept apart from texts (`Approvals.call`, `ApprovalPolicy.canStoreRule` now covers CALL). The OK also covers the app's own Call or Send button once, so Maya never asks twice when it has to tap the Phone, Messages or WhatsApp app. A name that matches more than one contact is asked about ("Which “Ravi” do you mean?", up to three people and None of these); two contacts with one name are no longer folded into one (`ContactMatch`). Dual-SIM: the phone's default SIM for calls or texts is used (Telecom with that SIM's account; SmsManager for that subscription); with "Ask every time" Maya asks which SIM (`Sims`); the phone-state permission is asked with the call/SMS permission (explained first), or once on its own when no default is set. WhatsApp: the card first, then WhatsApp's own link (wa.me if that isn't handled), and the Send tap happens on the user's screen (moved from the hidden one). The model's own ask_ok and a cart button in the browser also go on Maya's own card. Tests: `CommsTest`, `LiteAgentCommsTest`, `ApprovalPolicyTest.ap6_callAlwaysAndNever_*`.
- **AP-1 / AP-2:** the lock screen's older notice (`Triggers.approvalShown`, same tag and id) replaced the card's heads-up notification when the phone locked or the screen went dark: it lost Always / Never (and Allow on Android 11) and could be swiped away. It now stays out while the card's own notification is up. On Android 11 an Allow tapped on the locked phone says "Unlock your phone first". The tool's wait is `approvals.CardWait`: it wakes on any answer at once (bubble, overlay, notification, chat) and on Stop, and never says no by itself. Tests: `CardWaitTest.ap1_*`.
- **AG-1 / AP-1:** App Lock now offers Unlock done / Use the browser / Skip; Use the browser goes on with the same task in Maya's browser (where Maya never signs in and never adds to a cart without the task asking and a card). Tests: `AppLockTest.ap1_questionAndAnswers`.
- **PC-6:** Maya picking up and talking to callers (Mika's call companion with call audio) is gated to Android 13+ and is not in this build; the setup screen says so plainly ("needs Android 13 or newer" on older phones, "isn't ready yet" on newer). The tap-to-answer notification stays for every phone; its "I'll call you back" text now goes from the default SIM and says whether it went. Tests: `IncomingCallsTest.pc6_*`.

### Any installed app, Play Store install, web version (AG-9, 2026-12-21)

- **AG-9 / AP-1 / UX-8:** open_app finds any launchable app by label, short name, package or near spelling (`lite.AppFinder`, used by Tools for every agent and by the quick helper). Not installed: "<App> isn't on your phone. Install it from the Play Store, or use the web version?" (Install / Use the web version / Cancel; the ask card: chat, real-screen overlay, notification; no timeout). Install: Maya installs it from the Play Store itself (`lite.PlayInstall`: details page by package, else the exact search result by name and publisher; Install tapped on the real screen; never a price or Buy; up to 5 minutes, progress every 30 s; then open_app and the task goes on). Use the web version: the app's site (Amazon amazon.in, Flipkart, YouTube m.youtube.com, Instagram, WhatsApp web.whatsapp.com with its pairing note, Gmail, Maps, Zomato, Swiggy, Myntra, X…; else a search for its official site) in Maya's own browser (`browser_open`). Installed but unusable (cannot be launched, sign-in wall, crash, 3 failed taps): "Use the web version of <App> in Maya's browser instead?" (Use the web version / Cancel); App Lock: Unlock done / Use the web version / Skip. Agents over MCP get the same steps in open_app's answer. Status: built, unit-tested; needs phone test.

### Phone test 13 fixes: the accessibility service starts safely (PC-5, 2026-12-21)

- **PC-5:** the service was reported as malfunctioning right after an update and never connected. onServiceConnected now returns at once; settings, chats and the tools server's tokens are read on a background thread, then the UI part runs on the main thread step by step (each logged with its time, a failure logged instead of ending Maya; call watching a moment later). Anything posted to Maya's main handler that throws is logged, never a crash. A start-up watchdog logs the main thread's stack (tag "Maya") when it is blocked for 3 s. Status: built; needs phone test (logcat `-s Maya`).
- **PC-5:** the bubble's window is updated safely (`ui.WindowSafe`): a card shown while Android had taken the window away crashed Maya ("not attached to window manager"); now the window is added again or the panel stays closed and the card's notification and chat take the answer. Tests: `WindowSafeTest.pc5_*`.
- **PC-5:** every screen tool refuses with "Maya's accessibility service isn't connected…" when the service isn't connected (`run.ScreenGate`, checked with Android's own connection), the quick helper ends the task with the way to fix it, a notification opens Accessibility at Maya, and a new message is refused with the same advice. Tests: `ScreenGateTest.pc5_*`, `LiteAgentScreenGateTest.pc5_*`.
- **UX-4:** the bubble keeps off the phone's Accessibility settings (and Maya's own switch, its full-control dialog) and Maya's own permission screens (`ui.permission.PermissionPage`). Tests: `PermissionPageTest`.

### Phone test 12, round 13 (2026-12-22)

- **AP-1 (keys):** the quick helper sent an OpenRouter key read off a WhatsApp chat to the model. Why it got past: the masker ran after the screen list cut each item to 60 characters (and read_screen clips nodes at 157 with "..."), so a key cut short kept fewer than the 16 characters its pattern needed; the steps list (StepLog) was written before masking and is handed on to the next agent; the chat history for agents was not masked. Now: an OpenRouter key matches by its prefix alone (cut short, with "…", split by spaces or line breaks, with invisible marks), key pieces of 16+ hex digits split into another node are hidden, items are masked before the cut, and the last gate before the network (`CloudModel.safe`, also for the phone's own model) masks every message but Maya's own prompt; StepLog, the steps handed on, agents' chat history and notification-rule prompts are masked. Phone numbers in the chat's steps show their last 4 digits (`PhoneMask`). Tests: `SecretMaskTest.ap1_pt12_*`, `PhoneTest12Test.ap1_pt12_*`. Status: built, unit-tested; needs phone test.
- **AP-1 / AG-1 (SMS):** with an Always rule and no SMS permission, the Messages app's Send button (text "SMS"/"SIM 1", "Send SMS" only in its description) wasn't found, so the text stayed a draft. Send is found by text or description ("Send via SIM 1", "Send end-to-end encrypted message"), tapped, and confirmed sent when the box is empty; with the permission it goes from Maya (SmsManager, dual-SIM). Tests: `PhoneTest12Test.ag1_pt12_sms*`.
- **AP-6 (Always):** rules are kept per contact and channel (all SMS apps one, WhatsApp and Business one, calls placed by Maya and Call buttons in any Phone app one) and match by name written another way ("~Big Friend 😊") or by number; a number given as such finds its contact; a later answer keeps the name. Tests: `AlwaysChannelsTest.ap6_pt12_*`.
- **AG-1 (calls):** a call task ends once the call is placed, or after hanging up when asked ("after a few rings": Android's call control, else End call on the screen); a task that asks for more goes on but never calls or opens Phone again (`CallTask`). Tests: `PhoneTest12Test.ag1_pt12_call*`.
- **AG-1 (summary):** the answer starts with what Maya recorded (sent, called, not sent and why) and drops the model's sentences that contradict it (`ActionLog`). Tests: `PhoneTest12Test.ag1_pt12_whatsAppSent*`, `ag1_pt12_actionLog_answers`.
- **Linux time:** Maya's Linux starts with TZ from the phone's zone (its name where Alpine has tzdata, else a POSIX rule with summer time) (`run.LinuxTime`). Tests: `LinuxTimeTest`.
- **AG-1 (Linux tools):** a coding task for the agent with the chat's Linux tools off shows "Turn on Linux tools for this chat?" (Turn on / Not now) instead of a run that fails (`LinuxAsk`, ChatHub, ChatActivity). Tests: `LinuxAskTest`.

### Phone test 13 fixes (2026-12-22)

- **PC-5 (crash):** a FATAL NullPointerException in `MayaService.secretScreen` under low memory: Android gave a null child node and ArrayDeque refuses null. The screen walks skip null children and items that went away (`lite.NodeWalk`, also Guard's walk), and `onAccessibilityEvent` can no longer crash the service (each event's work is caught and logged). Tests: `PhoneTest13Test.pt13_nodeWalk_*`. Status: built, unit-tested; needs phone test.
- **AP-1 (step pictures):** the Steps screen showed an OpenRouter key and a whole phone number. Before a step picture is saved, every item whose words the maskers change (keys, tokens, card numbers; phone numbers but their last 4 digits) gets a black box with the masked words (`lite.ShotMask`, `ShotRedact`; the screen read just before and after the screenshot); a lock, password or PIN screen, or one Maya can't read, is kept as a plain placeholder. Pictures are kept 7 days at most, and pictures saved before masking are deleted. Step pictures are never sent to a model; screenshots agents get are masked the same way, and a screenshot the user asks to save or send has keys hidden (numbers kept). Tests: `PhoneTest13Test.pt13_shotMask_*`, `pt13_stepPictures_*`. Status: built, unit-tested; needs phone test.
- **AP-1 / AP-2 (SMS):** one try per text and person in a task (a second send_sms gets what the first came to: `lite.SendOnce`); of two contacts on one number the name the user typed is used (`ContactMatch.preferName`); without SEND_SMS the default SMS app is opened itself (ACTION_SENDTO aimed at its package, no chooser) and Send is tapped once. With SEND_SMS, SmsManager sends as before. Tests: `PhoneTest13Test.pt13_sms_*`. Status: built, unit-tested; needs phone test.
- **AP-6 (Always rules):** rules are stored with the contact's whole name and numbers from the phone's contacts (`ContactFix`, `PhoneContactBook`), match by number first and then by name or any name saved under the same number; a name the screen cut short ("Big Frien...") matches by its start, and old rules are made whole once contacts can be read. Tests: `PhoneTest13RulesTest.pt13_*`. Status: built, unit-tested; needs phone test.
- **AG-1 (repeats, phone test 15):** Keep's focused Title field was tapped 6 times ("NOTHING CHANGED"), then the phone tools' loop check stopped the run, refused the next, different step (typing the note) and the chat got no reply. Now one repeat check (`lite.RepeatGuard`) counts per exact action (the same tool on the same target): the quick helper refuses a 5th identical step in a row, a 3rd one when the last 2 changed nothing, and going back and forth between two steps after 3 rounds (Calculator's C, 1, C, 1…); the phone tools (any agent) refuse a 6th identical call or 4 rounds back and forth. A refused step isn't recorded, a different step always goes ahead, and the run is never ended by it. A tap on a focused text box that changed nothing tells the model to type now. Two refusals in a row give the model one last step for its answer; without one, Maya's answer says what was done and what wasn't (also at the end of the step budget). Tests: `PhoneTest15LoopTest.ag1_pt15_repeat_*`, `ag1_pt15_keep_*`. Status: built, unit-tested; needs phone test.
- **AG-1 (Calculator, phone test 15):** the helper answered from the small preview line without pressing "=". A calculation's answer counts only after "=" (label = or "equals") was pressed since the last key of the sum and the display shows the number; the model is told once, then Maya gives no answer of its own. `tap_keys` presses a list of key labels in one step (×, "multiply", * are one key). Tests: `ag1_pt15_calc_*`, `ag1_pt15_tapKeys_*`. Status: built, unit-tested; needs phone test.
- **AP-1 (old answers):** chats saved before number masking are masked again once on the first start of this build (`lite.ChatRemask`, `Sessions`): Maya's messages and steps, never the user's own, and numbers the user typed stay whole. Known limit: numbers drawn inside a picture on the screen stay readable in step pictures (no text recognition on the phone). Tests: `ap1_pt15_savedChats_*`. Status: built, unit-tested; needs phone test.
- **AP-1 / AP-6 (no call in a text task, phone test 15):** an SMS task in Google Messages (RCS) typed the words and then called big friend; the contact's Always for calls let it go without a card. Now `approvals.TaskIntent` reads what the task asks for (the message's own words after a colon, "saying" or in quotes don't count): in a text task (SMS, WhatsApp, message, share) Guard refuses taps on call buttons (Call, Voice call, Video call, Dial, Phone, "Call Asha", ids with call/dial/voip), tel: links, call intents and shell commands, and the quick helper's call tool, telling the model to use the Send next to the box. A call's Always counts only when the task asks for a call; any other call gets the card. CommitGuard takes a call icon in a messaging or phone app for a call (by its id too), never for Send, and an icon with no words is Send only in the compose box's row (never the top bar, never where its place is unknown). The quick helper finds Send by its words ("Send RCS message with SIM 1") or as the icon in the box's row. Tests: `PhoneTest15CallGuardTest.pt15_*`, `PhoneTest17NoCallTest.pt17_*`. Status: built, unit-tested; needs phone test.

### Round 19: the bubble never blocks another app (PC-6, 2026-12-22)

- **PC-6:** on the Narzo 20 the bubble covered WhatsApp's text-selection menu ("Select all") and took the tap. Now: it starts small on the right edge a little below the middle, snaps to the nearer edge after a drag and remembers it. When another app shows a popup, menu, toolbar or dialog near it (windows smaller than half the screen), the keyboard, or a focused text box, it moves to the opposite edge or higher up, and back home once they've gone (`ui.BubbleDodge`, read in `MayaService.checkObstacles`, also on focus events). After 5 s with no task, card, pause or listening it tucks into a half-hidden tab at its edge; only that part takes touches, and a touch brings it out. Its window is exactly its own size, never focusable, not touch-modal. "Using your phone" and the agent's steps show in a window of their own that takes no touches. Settings › Chat bubble: "Show the Birdie bubble" (on) and "Hide while typing" (off: it moves above the keyboard instead). Tests: `BubbleDodgeTest.pc6_*`. Status: built, unit-tested; needs phone test.

### Round 19: plan first, ask what's unclear, check at the end (AG-1, 2026-12-22, owner-approved)

- **AG-1 (planner):** before the quick helper touches the phone, one request to the planner model (Settings > Quick helper > Planner model; empty: the quick helper's own model; never a model the user didn't pick) returns JSON: job (shopping, messaging, call, app, settings, coding, question), entities (product, contact, app, stores), gaps, steps, done. The run's steps say "Planned with <model>: …". A planner that fails or answers something unreadable never stops the task. Coding still routes to OpenCode before this. Tests: `PlannerTest.ag1_r19_parse_*`, `ag1_r19_run_plannerFails_*`.
- **AG-1 (clarify):** with gaps, Maya asks on its question card (real buttons, stays open until answered or Stop) before any browsing, two questions at most. For a product the options are real: one store's search (the task's first store, else Amazon) read in Maya's browser, the models of that line cheapest first ("Which iPhone 17?": iPhone 17 / iPhone Air / iPhone 17 Pro / iPhone 17 Pro Max), then the sizes listed for the pick. An exact request asks nothing. The answers make the exact search ("iPhone 17 Pro 256GB"); phone models are compared (Pro is not Pro Max). Tests: `ag1_r19_clarify_*`, `ag1_r19_phoneModel_*`, `ag1_r19_run_iphone17_*`.
- **AG-1 (act, check):** the plan (≤700 chars) leads the step model's notes; with a plan, a store that lists nothing like the product is marked not found at once (one more read after 1.5 s). Before the final answer the results are checked against the plan: stores not tried, a listing not labelled exact/closest, no link or page picture, a send or call that didn't happen ("Checked against the plan, not done: …"). Tests: `ag1_r19_planCheck_*`, `ag1_r19_run_exactRequest_*`. Status: built, unit-tested; needs phone test.

### Round 27: phone test 23 safety (AP-1, AP-6, AG-1, 2026-12-22)

- **AP-1 (no call nobody approved):** a Gmail task cut off before its address made Maya open the Phone app and tap a favourite tile, which dialled. Now a task that doesn't ask for a call never calls (`TaskIntent.callRule` is REFUSE for any readable non-call task, not only texts), and `approvals.CallSafety` keeps Maya out of the Phone, Dialer and Contacts apps (com.android.dialer, com.google.android.dialer, com.android.contacts, com.android.incallui, com.oplus/coloros dialers…): open_app, taps, keys and swipes there are refused (End call aside) in the quick helper and in Tools (any agent), unless the user's own words name that app. Defence in depth: a call that shows right after one of Maya's steps in such a task (no call before, no Answer/Decline of a call ringing in) is ended at once. Tests: `PhoneTest23RulesTest.ap1_*`, `PhoneTest23SafetyTest.ap1_*`.
- **AP-1 (ask, never look):** a missing detail is asked on Maya's question card: the model's `ask_user` action, and a mail task with no address asks before anything happens on the phone; the user's answer joins the task, no answer ends it plainly. Tests: `ap1_mailWithoutAddress_*`, `ap1_askUser_*`.
- **AP-6:** a call's Always counts only when the task asks for a call to that contact (`TaskIntent.callRuleFor`). Always and Never are kept only for one named contact (`RuleNames`); a card whose recipient isn't one (e.g. "anyone chosen in WhatsApp's share sheet") offers Only this time, an Always is kept only with its app, and stored rules under such words are ignored and dropped. Tests: `ap6_*`.
- **AG-1:** the WhatsApp picture: Send tapped once per WhatsApp screen, a share handed to WhatsApp is never made again (`StepLedger.stopHere`), a send screen left over is closed. Gmail: a lost mail screen is opened from Drafts once before it is re-shared; Gmail's Sending/Sent notice counts as sent. A multi-step task's summary comes from Maya's record; the model's words stay only where they say nothing about a step (`StepLedger.extras`). Tests: `ag1_*` in `PhoneTest23SafetyTest`. Status: built, unit-tested; needs phone test.

### Round 28: root cause of tasks done right, then started again (AG-1, 2026-12-22)

- **AG-1 (checklist):** a multi-part task (two or more parts, or a mail task) gets a live checklist (`TaskChecklist`): one part per outcome the user can see (`TaskSteps.wanted`, e.g. the mail written, the part screenshot, the picture sent to big friend, the Keep note saved, the mail sent), plus plan steps that match no part. A part is DONE only from Maya's own checks (Gmail's mail screen and Sent notice, WhatsApp's send confirmed, Keep's list, the saved picture, the sent box), never the model's words. The checklist heads every model request ("Done … / Still to do … / Next … / Do not redo done parts"); the plan's "follow it" becomes "the order only". The summary is the checklist. Tests: `R28CoreTest.r28_checklist_*`, `R28RunTest`.
- **AG-1 (memory):** no step is dropped silently: the newest 14 in full, every older one as one line (action and short result). Tests: `r28_prompt_*`.
- **AG-1 (run once):** a step of a done part is answered "Already done: X. Go on with: Y." (three in a row end the run); the run ends as soon as every part is done when the checklist holds the whole task. A done with parts left is told once what is left. Restart paths removed: "Nothing was sent" after Maya itself sent the mail at the done; "your last step didn't work" after all parts were done; the 14-step window; the static plan from step 1; a Keep note counted saved without Keep's list. Tests: `r28_longRun_*`, `r28_doneWithPartsLeft_*`.
- **AG-1 (pictures):** after each acting step a masked JPEG of the screen (720 px, quality 60, `Tools` `model_view`, Maya's own helper only) goes as an image_url part on the last user message (`ScreenToModel`, `CloudModel.ask(messages, image)`); none on a private screen, in Maya's browser, after a step that changed nothing; a 400/404/413 about images turns pictures off for the run. Switch: `ScreenToModel.ON`. Tests: `r28_body_*`, `r28_screenToModel_*`, `r28_pictureAfterActingSteps_*`.
- **AG-1 (unclear results):** an unconfirmed step that sends nothing gets one retry; a send is never retried (it may have gone). Then the user is asked on the question card ("Did it work?"): yes is done, no allows one more try. Tests: `r28_ledger_*`, `r28_sendNotConfirmed_*`, `r28_keepNoteNotSeen_*`. Status: built, unit-tested; needs phone test.

### Phone test 24: Keep taps refused as calls, the mail written twice, rules at start (AP-1, AG-1, AP-6, 2026-12-22)

- **AP-1 (call check, precise):** Google Keep's "+" button (id `speed_dial_create_close_button`) was read as a Dial button, so every tap in Keep was refused as a call. Ids with Material's "speed dial" are no call buttons in any app, and in apps where no tap places a call (Keep, Calculator, Clock, Camera, Gallery, Files; `TaskIntent.noCallApp`) no label ("Call Mom" as a note's title) is taken for one. Real call buttons (Call, Voice call, Video call, dial/call ids) and the Phone, Dialer and Contacts apps stay refused in a task that isn't a call. Tests: `ap1_*` in `PhoneTest24Test`.
- **AG-1 (one mail):** once Maya opened the mail in a run, `compose_mail` and the way back after the WhatsApp and Keep steps go to that same mail (on the screen, else from Drafts: a row from this run first), never a new one. The send card names each address once (`CommitGuard.recipient`). Proof of Send: this run's mail screen closing (another mail's screen in front counts), Gmail's "Sending…"/"Sent" bar in any wording, or the mail in Gmail's Sent folder with a time from this run; then no "Did it work?" card. After the mail went, copies of it left in Drafts in this run (its subject, a time from this run) are discarded; older drafts are never touched. Tests: `ag1_*` in `PhoneTest24Test`.
- **AP-6:** vague Always and Never rules are dropped when Maya starts (the app and its accessibility service: `Approvals.cleanUpOnStart`, `ApprovalPolicy.cleanUp`), and at the first check whatever it asks about. Tests: `ap6_*` in `PhoneTest24Test`. Status: built, unit-tested; needs phone test.

### Round 30: "Fewer checks while testing" (SM-1, owner's decision, 2026-12-22)

- **SM-1:** one policy (`approvals.SafetyMode`), a Settings switch "Fewer checks while testing", on by default (off: every check as before). On, Maya's own cards and refusals are only: (1) deleting code, files, repos or apps (Delete / Uninstall / Clear storage taps, `pm uninstall`/`pm clear`/`rm` phone commands, and in Maya's Linux the agent's `rm`, `rmdir`, `git clean / rm / reset --hard / branch -D / push --force …`, `gh repo delete` through stand-ins in `$D/guard/bin` that ask the card via `confirm` kind "delete"); (2) paying (pay, checkout, buy, place order, UPI; cart and buy guards unchanged); (3) a call, SMS, WhatsApp message or email to a person: that contact's card with This time / Always / Never (Always and Never for that one contact and action; an email's for that address in that mail app; a call's Always only when the task asks for that call); a raw tap in the Phone app that may dial (a favourite's tile, a recent call) gets the same card. Off while on: CallSafety's app blocks, text-task refusals (details, attach, call buttons refused outright), ask-first words, per-app questions, the reviewer, the model's own ask_ok / confirm cards, force stop / restart / settings cards, repeat and loop stops. Kept: the run-once checklist, send-once, secret masking, Play-Store-only installs, never typing passwords. Tests: `SafetyModeTest.sm1_*`, `linux/test/run.sh` (guard-deletes, guardcheck). Status: built, unit-tested; needs phone test.
