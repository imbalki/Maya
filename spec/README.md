# Maya specification

Maya is built spec-first. This folder is the source of truth for what Maya must do.

## Rules

1. **Every requirement has an ID** (`AG-1`, `PC-3`, ...). IDs are never reused or renumbered; a dropped requirement is
   marked *Withdrawn* and keeps its ID.
2. **Every requirement has a "Done when"**: an acceptance test that a person (or a script) can run and get a clear
   pass or fail.
3. **Code and tests cite IDs.** A class, function or test that implements or checks a requirement names its ID in a
   comment (`// AP-1`), and commit messages name the IDs they touch.
4. **A module is done only when all of its IDs pass on the test phone**: realme Narzo 20 (RMX2193), Android 11, 4 GB RAM.
   Passing in an emulator or on another phone is noted but doesn't count.
5. **Changes to a requirement go through this folder first**, in the same commit or before the code that follows it.

## Status table

Each module file ends with a status table: ID, state (`todo`, `in progress`, `pass on Narzo 20`, `fail`), date and
evidence (test name, log, screenshot).

## Modules

| File | IDs |
|---|---|
| [agents-and-signin.md](agents-and-signin.md) | AG-1..7, PR-1..2 |
| [phone-control-and-approvals.md](phone-control-and-approvals.md) | PC-1..6, AP-1..6 |
| [local-models-and-voice.md](local-models-and-voice.md) | LM-1..6, VO-1..4 |
| [memory-miniapps-widgets.md](memory-miniapps-widgets.md) | ME-1..5, MA-1..2, WI-1..2 |
| [first-run-ux.md](first-run-ux.md) | UX-* (being redesigned) |

## Reference sources

Copies of the two projects Maya started from are kept outside this repo, in the project workspace under `maya/reference/`, for reading only. Maya code never imports from them directly.
