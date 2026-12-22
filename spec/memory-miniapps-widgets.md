# Memory, mini apps and widgets

IDs: ME-1..5, MA-1..5, WI-1..3. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

## Memory

### ME-1

Memory mode on/off, with a notification always shown while on.

**Done when:** turning it on shows the notification; off removes it.

### ME-2

Keeps screen text and notifications; audio and screenshots off by default.

**Done when:** audio stays off until switched on; mic indicator shows.

### ME-3

Never keeps banking, payment, password-manager apps or incognito tabs; user can add apps.

**Done when:** text from an excluded app never appears in search.

### ME-4

Search in plain words, results show source app and time.

**Done when:** "Where did Ravi say the meeting is" finds the message.

### ME-5

Stored only on the phone; delete all in one tap.

**Done when:** after delete, search returns nothing.

## Mini apps

### MA-1

Maya builds a mini app from a request and saves it.

**Done when:** "Make a petrol log" gives a working app that keeps entries.

### MA-2

Mini apps can't reach phone tools without the same approvals.

**Done when:** a mini app asking to send SMS gets the approval prompt.

### MA-3

Maya's mini-app host (owner-approved "Maya writes, Maya runs", Dec 22): a mini app is a folder in Maya's files
(index.html, app.js, style.css, manifest.json, data.json, files/ for its pictures), run full screen in a sandboxed
WebView from WebView's reserved host. The page gets only `window.maya`: getData/setData, rows/addRow/updateRow/deleteRow
(saved in data.json), pickImage, ocr(path) and askModel(prompt) through the user's own online model (the one that
wrote the app, else the quick helper's; never one Maya picks), toast, exportCsv, setWidget, onShare. "My mini apps"
lists them (Home row once there is one; Settings, Mini apps and widgets).

**Done when:** a mini app keeps its rows across restarts and its ocr() reads a payment screenshot with a vision model.

### MA-4

"Add to a Maya mini app" in Android's share sheet (pictures): the picture is copied into the mini app's folder and
handed to its `maya.onShare`; straight to the one app that takes pictures, else a choice.

**Done when:** sharing a GPay/PhonePe screenshot adds a row to the expense tracker.

### MA-5

The agent path: a widget or mini-app request goes to Maya's quick helper (QuickRoute; an Android app/APK still goes to
the agent); the planner classifies it as job "miniapp"; the user's model writes the files in Maya's strict format
(=== FILE: name ===); Maya checks them (format, brackets, then a hidden WebView load that catches JavaScript errors),
asks the model once to fix what is wrong, saves, opens the app and offers the widget on its card. "Change my <app> to
…" sends the app's files back to the model. Agents (OpenCode) get the same tools over MCP (list/read/save/check/
open/pin_mini_app) and the mini-app skill. Nothing task-specific is built into Maya.

**Done when:** "Build me a home-screen widget to track expenses…" makes a working app with its widget on the phone.

## Widgets

### WI-1

Widget templates: checklist, counter, next event, countdown.

**Done when:** each can be placed on the home screen and updates.

### WI-2

Custom widget: Maya writes and builds a small app on the phone and installs it with the user's yes.

**Done when:** a requested widget appears after the user approves the install.

(Superseded for widgets by WI-3, Dec 22: Maya runs the widget itself, no APK; the APK path stays for bigger apps.)

### WI-3

One generic home-screen widget, "Maya mini app": each placed widget shows one mini app's title and up to four summary
lines from its data (the manifest's widget lines: count/sum/avg/min/max/last/first over all/today/week/month/year, or
the app's own setWidget lines), redrawn whenever its data changes; a tap opens the app. Maya asks the home screen to
pin it (requestPinAppWidget) when the user says yes on its card; placed by hand, a set-up screen picks the app.

**Done when:** the expense tracker's widget shows this month's total and the last payment, and updates after a share.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| ME-1 | todo | | |
| ME-2 | todo | | |
| ME-3 | todo | | |
| ME-4 | todo | | |
| ME-5 | todo | | |
| MA-1 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppStoreTest, MiniAppMakerTest |
| MA-2 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppStoreTest (own folder only), MiniAppWebTextTest (no network); no phone tools in the bridge at all |
| MA-3 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppDataTest, MiniAppWebTextTest |
| MA-4 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppStoreTest (share route) |
| MA-5 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppMakerTest, MiniAppIntentTest, QuickRouteTest |
| WI-1 | todo | | |
| WI-2 | superseded by WI-3 | 2026-12-22 | |
| WI-3 | built, unit-tested (needs phone test) | 2026-12-22 | MiniAppDataTest (summary), MiniAppStoreTest |
