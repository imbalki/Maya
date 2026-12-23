# Upstream

Maya's branch `buddy-base` starts from the upstream project's own git history
(https://github.com/ghorbelhamdi/buddy-android, Apache-2.0), at commit
`cba0dd17642475e7bfee8787cf55423b043179d5` (upstream version 2.9.1, versionCode 561).
The upstream history is kept, so later upstream commits can be merged with
`git fetch upstream && git merge upstream/main`.

## Rename mapping (one mechanical pass, then hand edits)

Applied to every tracked text file except LICENSE and the proot / libandroid-shmem submodules,
and to file names:

| Upstream | Maya |
|---|---|
| `app.buddy.assistant` (package, namespace, authorities, actions) | `app.maya` |
| `app/buddy/assistant` (source folders) | `app/maya` |
| `Java_app_buddy_assistant_` (JNI names in native/pty.c) | `Java_app_maya_` |
| `ghorbelhamdi/buddy-android` (repo links, updater) | `imbalki/maya` |
| `ghorbelhamdi.github.io/buddy-android` | `imbalki.github.io/maya` |
| `BUDDY` / `Buddy` / `buddy` (any other place, case kept) | `MAYA` / `Maya` / `maya` |

So `BuddyApp` → `MayaApp`, `BuddyService` → `MayaService`, `BuddyEngine` → `MayaEngine`,
`linux/buddy-run` → `linux/maya-run`, `/root/.buddy` → `/root/.maya`, `libbuddypty.so` → `libmayapty.so`,
`Downloads/Buddy` → `Downloads/Maya`.

Kept as they are, because they name files hosted elsewhere: the on-phone model downloads
`ghorbelhamdi/gemma-4-E2B-buddy-GGUF` and `ghorbelhamdi/Qwen4-35B-A3B-buddy-experts` (Hugging Face) and
the engine source `ghorbelhamdi/buddy-engine` (tools/engine_*.sh; the engine is not built by Maya's CI).

Hand edits after the pass: README header (upstream badges and press links removed), NOTICE added,
`.github/workflows/shipped.yml` removed, `.github/workflows/build.yml` replaced by Maya's debug build.

When merging a new upstream commit: merge, then run the same mapping over the files the merge brought in
(git's rename detection carries most edits into the renamed files by itself).

## Maya changes on top (see docs/MAYA-STATUS.md)

- applicationId `app.maya`, fixed debug key `app/maya-debug.keystore` (test builds install over each other)
- launcher icon (Birdie)
- OpenRouter key on first run, OpenCode with the user's OpenRouter model as the default
- per-contact approvals for calls, texts, WhatsApp and mail; "Fewer checks while testing"
- gallery picture attached to a mail (phone tool)
- no call placed by a task that doesn't ask for one
