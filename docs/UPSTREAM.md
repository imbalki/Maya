# Upstream

Maya starts from an open-source Android app, imported once and renamed so that the app shows and identifies itself only as Maya.

| | |
|---|---|
| Upstream repository | https://github.com/ghorbelhamdi/buddy-android |
| Upstream commit | `f2e4d02cffc09c2a875566a2b3ac2d81c47c0632` (2026-12-15, app version 2.9.0, versionCode 496) |
| Upstream licence | Apache-2.0 (kept as `LICENSE`; third-party licences kept in `third_party/` and `tools/engine-licenses/`) |
| Imported | 2026-12-20, as a shallow clone; the tree was copied without its git history |

## What was changed on import

- Package, applicationId and namespace `app.maya`; Java sources moved to `app/src/{main,github,fdroid}/java/app/maya/`.
- JNI symbols in `native/pty.c` follow the new package (`Java_app_maya_Pty_*`).
- Every class, file, script (`linux/maya-run`, `maya-browser`, `maya-copilot`, `maya-vibe`), Linux path (`/root/.maya`),
  environment variable, notification channel, preference key and user-visible string in all 20 languages renamed to Maya.
  Turkish and Polish case endings were adjusted for the new name.
- Links to the upstream repository were pointed at `MAYA_OWNER/maya`. `MAYA_OWNER` is a placeholder (not a valid GitHub
  user name, so the self-updater and links fail closed) to be replaced once the Maya repository exists.
- The workflow builds a debug APK only.

## Names that still point at upstream artifacts

These are names of things published by the upstream author outside this repository. Renaming them would break the
download or the build, so they were kept as they are:

| Name | Where | Why |
|---|---|---|
| `https://github.com/ghorbelhamdi/buddy-engine` | `tools/engine_for_gradle.sh`, `tools/engine_from_repo.sh`, `docs/QWEN4.md` | separate repository of the optional Qwen4 engine |
| `build/buddy-engine` | same scripts | file that engine's build produces |
| `libbuddy_q8_skel.so`, `buddy_q8_skel_handle_invoke` | `MayaEngine.java`, `tools/pack_maya_engine*.py`, `tools/MAYA_ENGINE.md` | DSP module name and symbol compiled into that engine |
| `BUDDY_ENGINE_KEY`, `BUDDY_THINK` | `MayaEngine.java`, `tools/MayaEngineTest.java` | environment variables the engine binary reads |
| `ghorbelhamdi/gemma-4-E2B-buddy-GGUF`, `gemma-4-E2B-buddy-Q6_K.gguf` | `OnPhone.java` | Hugging Face model repository and file (pinned by commit and SHA-256) |
| `ghorbelhamdi/Qwen4-35B-A3B-buddy-experts` | `OnPhone.java` | Hugging Face repository of the engine's expert overlay |
