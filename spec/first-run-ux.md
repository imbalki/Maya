# First run and everyday UX

IDs: UX-1..8. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

Maya is for people who have never set up an AI tool. Screens are spacious, with little text, and the app leads the user
through each step.

### UX-1

Guided first run: welcome, how it works (picture), connect Maya's brain, first task.

**Done when:** a first-time user finishes setup without help in under 3 minutes.

### UX-2

Connecting the AI is one sign-in: OpenRouter (free to start) or OpenCode Go, with a picture of what happens next; no key copying.

**Done when:** sign-in completes on the Narzo 20 and returns to Maya.

### UX-3

No permissions asked up front; each is asked when a task first needs it.

**Done when:** fresh install asks for nothing until a task needs it.

### UX-4

Permission guide: picture, Take me there, returns and resumes the task by itself.

**Done when:** turning on the accessibility permission resumes the cab task.

### UX-5

Home shows a short list of suggestions (five, as in the mockup Main), a big mic and one text box; 3 tabs only (Home, Tasks, Settings).

**Done when:** matches the mockup.

### UX-6

Extra features (background work, memory, mini apps, phone models, more agents) are off by default and switched on in Settings or when Maya offers them.

**Done when:** fresh install shows them off; Maya offers one when a task needs it.

### UX-7

The tour can be replayed from Settings and from the help button.

**Done when:** Show me how opens the welcome screens.

### UX-8

Plain words on everyday screens: no technical terms such as API, MCP or model file names.

**Done when:** a word check of everyday screens finds none.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| UX-1 | built, unit-tested; needs phone test | 2026-12-20 | `ui.firstrun.FirstRunActivity` (launcher's first screen via `MainActivity` + `ui.LaunchRouter`); `LaunchRouterTest`, `FirstRunStateTest` |
| UX-2 | built, needs phone test | 2026-12-20 | Connect Maya's brain screen calls `ui.firstrun.BrainSignIn` (default: existing OpenRouter sign-in and OpenCode screen). OpenRouter's sign-in still needs the accessibility switch (its answer is taken inside that service): TODO PR-1. OpenCode Go is still a key, after OpenCode is installed: TODO AG-1. `FirstRunStateTest.ux2_*`. Phone test 1 (Narzo 20, 2026-12-21): the choice-card tags ("Free to start", "$10 a month") wrapped one letter per line; fixed (title and tag in a FlowRow, tag one line, never squeezed; "What happens next" steps share the width) |
| UX-3 | built, unit-tested; needs phone test | 2026-12-20 | Start-up notification request removed from `MainActivity`; tasks name their needs (`ui.home.Suggestions`); `PermissionGuideTest.ux3_*`. Typed tasks don't name needs yet: the agent's phone tools still meet the switch when they run (PC module) |
| UX-4 | built, unit-tested; needs phone test | 2026-12-20 | `ui.permission.PermissionGuideActivity` (picture, Take me there, re-check on return, comes back by itself while the user is in settings); `PermissionGuideTest.ux4_*` |
| UX-5 | built, unit-tested; needs phone test | 2026-12-20 | `ui.home.HomeActivity`; Tasks opens the existing chat list for now; `HomeAndSettingsTest.ux5_*` |
| UX-6 | built, unit-tested; needs phone test | 2026-12-20 | `ui.settings.MayaSettingsActivity`, flags in `ui.settings.Features` (file `maya_ux`); switches are flags only for now, the features don't read them yet; `HomeAndSettingsTest.ux6_*`. Phone test 1 (2026-12-21): tapping a row's name toggled its switch; now the name opens the page and only the switch toggles (`ui.components.PageSwitchRow`, `SettingsRowTapsTest.ux6_*`); Models on this phone opens the new catalogue |
| UX-7 | built, needs phone test | 2026-12-20 | Show me how (new Settings and old Settings' guide link) and Home's help button open `FirstRunActivity.replay` |
| UX-8 | built, unit-tested | 2026-12-20 | `PlainWordsTest` scans every string literal of the first run, Home, permission guide and Settings |

### Phone test 7 (Narzo 20, Android 11, 2026-12-21)

- **UX-4:** after turning on Maya's accessibility service, Maya didn't come back (two Back presses). Now the screen that sent the user there (the permission guide, Setup, Check Maya, the old guide) is remembered, and when the service connects it brings that screen to the front itself (`ReturnAfterGrantTest`).


### Phone test 8 (2026-12-21)

- The bubble covered a Start button in Maya's own screens: it now keeps out of every Maya screen (the Compose ones too, counted through the app's activity callbacks), also before Maya's first reply.
- The bubble's new-chat list wrapped "free · limited" one word per line: badges are one line now, and a long agent name is cut with "…" instead.
- Red error text is a polite live region, so TalkBack reads it when it shows or changes (`Ui.text` with the error colour; the Models page's space warning).

### Phone test 10 (2026-12-21)

- **UX-5 / AP-1:** one tap on a Home suggestion ("Tell someone I'm late") started a real task; a mis-tap did so three times. A suggestion now only fills the message box (the user edits it and presses Send; Send still checks the switches it needs, UX-3), the tour's first task does the same, and the suggestions step aside while the keyboard is up, so none slides into where the box sits when the keyboard goes down. Tests: `ChipTapTest.ux5_*`, `ux3_*`.
