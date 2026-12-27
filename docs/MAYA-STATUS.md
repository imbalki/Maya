# Maya on the upstream base: status

Branch `buddy-base`, started Dec 23, 2026 from the upstream project at `cba0dd1` (see UPSTREAM.md), because the
upstream agent path (a harness such as OpenCode, Codex or Antigravity driving the phone tools) worked on the owner's
phone and Maya's own quick helper did not. One path only: there is no quick helper.

Nothing here counts as done until it passes on the test phone (Narzo 20, Android 11).

## Kept from upstream, unchanged

Harness picker and on-demand installs (OpenCode, Codex, Claude Code, Antigravity, Pi, Hermes, ...), the phone tools
(MCP on 127.0.0.1:8765), the Steps screen with screenshots, "Add an instruction while it works", the background
browser panel, the question card (options, "Type my own answer", Skip), voice, Approvals (Ask), routines, schedules.

## Maya changes

| ID | What | Status |
|---|---|---|
| — | App id `app.maya`, fixed debug key, CI artifact `maya-debug-apk` | built, CI green |
| — | Renamed to Maya everywhere (mapping in UPSTREAM.md); NOTICE | built, CI green |
| UX-icon | Birdie launcher, notification and bubble icons; ring turns while working | built, needs phone test |
| AG-2 | First run: OpenCode + the user's OpenRouter key; model picked on the service screen; no silent fall back (OpenRouterSetup) | built, unit-tested, needs phone test |
| AP-6 | Texts and calls Maya makes itself: This time / Always for this contact / Never, for one contact with one number (SendRules, DirectRules) | built, unit-tested, needs phone test |
| SM-1 | Deleting, paying and sending ask in every app and in the browser, on every setting; everything else follows upstream's own per-app setting (Guard) | built, unit-tested, needs phone test |
| CS-1 | call_contact places no call in a task that doesn't ask for one | built, unit-tested, needs phone test |
| GA-1 | attach_picture phone tool: gallery picture to a new Gmail mail (GalleryAttach, GalleryPick) | built, unit-tested, needs phone test |

## Not ported (on purpose)

The quick helper (LiteAgent) and everything that served it: task splitting, the task checklist, leave-and-return
recipes, the Planner model, the mini-app / widget host (on hold), shopping research.
