# Local models and voice

IDs: LM-1..6, VO-1..5. Rules for IDs and "done" are in [README.md](README.md). Test phone: realme Narzo 20, Android 11.

## Local models

### LM-1

Model list from Hugging Face, sorted by the phone's RAM into Recommended (needs at most 45% of total RAM), May work (up to 60%) and hidden.

**Done when:** Narzo 20 shows Gemma 4 E2B and Bonsai, hides 8 GB models.

### LM-2

Download, load and delete a model, with file size and memory need shown first.

**Done when:** Gemma 4 E2B loads on the Narzo 20 and answers, or fails with a clear message.

### LM-3

Built-in server on 127.0.0.1 with an OpenAI-style chat endpoint.

**Done when:** OpenCode runs a prompt against the local model.

### LM-4

Both engines: llama.cpp (GGUF, Bonsai; build b11556 or newer) and LiteRT-LM (Gemma 4).

**Done when:** one model on each engine answers on the Narzo 20.

### LM-5

Tested badge per RAM size, from real test runs; speed and memory recorded.

**Done when:** Narzo 20 results stored and shown on the model card.

### LM-6

Connect to outside servers by URL (Ollama on PC, PocketPal).

**Done when:** Test button succeeds against Ollama on the PC.

## Engine decisions (2026-12-20)

- **llama.cpp (LM-3, LM-4): kept as it was.** OnPhone already downloads llama.cpp's official Android arm64 build from
  ggml-org's GitHub releases (pinned `b12800`, newer than the b11556 Bonsai 2 Q2_0 needs, checked by SHA-256) and runs
  `llama-server` with its OpenAI-style API on 127.0.0.1 through `/system/bin/linker64` (Android 10+ won't exec a file
  from app data directly). So no NDK build in CI and no `libllama-server.so` in the APK: the APK size doesn't change for
  llama.cpp (about 83 MB is downloaded on first use). The catalogue's `LocalServer` reuses that engine on port 8773
  (OnPhone's built-in list keeps 8772), CPU only, context 2048 and 8-bit keys on phones under 6 GB.
- **LiteRT-LM (LM-4): open question answered.** Google Maven's `com.google.ai.edge.litertlm:litertlm-android`
  0.20.0, 0.20.1 and 0.21.0 all declare `minSdkVersion="24"` in their AAR manifest (read by a CI job on 2026-12-20), so
  Android 11 is fine. Maya depends on 0.21.0 and runs `.litertlm` models on CPU inside its own process, behind
  `OpenAiShim` on the same 127.0.0.1:8773 address (text answers only; tool calls are not mapped yet). Its arm64
  library is about 10 MB; other ABIs are excluded from the APK.
- **Leftovers from the original project:** the optional "Maya Engine" (tools/engine_*.sh, `MayaEngine.java`, Qwen4
  35B only, Snapdragon 8 Gen 3 + 16 GB) still points at the original author's engine repo, and two OnPhone entries
  (the Gemma 4 E2B "Agent" fine-tune and Qwen4's expert file) still download from the original author's Hugging Face
  account. CI doesn't build that engine. Not changed here; to be removed or re-hosted.

## Catalogue sources (LM-1, VO-5)

- Seed list in the APK: `app/src/main/assets/models/seed.json` (12 chat models, 3 voice models, exact byte sizes from
  the Hub). Shown offline and first. `ramBytes` holds a published peak where known (Gemma 4 E2B .litertlm CPU: 1,733 MB);
  otherwise the file size is the memory need given to `modelFit` (45% / 60% of total RAM).
- Hub endpoints (public, no token; gated repos skipped): `GET /api/models?author=<org>&filter=gguf|litert-lm&sort=downloads&direction=-1&limit=8`,
  `GET /api/models/<repo>/tree/main?recursive=true` (whole tree with subfolders, paged by the `Link` header; sizes, LFS sha256), `GET /<repo>/resolve/main/<file>` (download, Range resume).
  Allow-list: google, litert-community, ggml-org, unsloth, prism-ml, Qwen, LiquidAI, openbmb. Cached 24 h.
- Sizes on screen are decimal (as Android's Files app): Whisper Tiny shows "32 MB" (30.7 MiB, the "31 MB" above),
  Sherpa English "73 MB", Whisper Base "148 MB" (141 MiB). Voice engines: Sherpa-ONNX is in the APK; whisper.cpp is not
  yet, so Whisper files are listed and downloadable but not used until VO-1 adds that engine.

## Voice

### VO-1

Speech to text: phone, OpenRouter (pick model) or local.

**Done when:** each of the three transcribes a test sentence.

### VO-2

Text to speech: phone voice, OpenRouter or local.

**Done when:** each reads a reply aloud.

### VO-3

Hold to talk and hands-free modes; English, Tamil, Hindi.

**Done when:** a Tamil sentence is transcribed with the cloud option.

### VO-4

Voice works with any agent.

**Done when:** a spoken request runs through OpenCode and Codex.

### VO-5

Local voice models listed by what the phone can run, like the AI models (Recommended, May work, hidden).

**Done when:** Narzo 20 shows Whisper Tiny (31 MB) and Sherpa English (73 MB) as Recommended.

## Status

| ID | State | Date | Evidence |
|---|---|---|---|
| LM-1 | built, unit-tested; needs phone test | 2026-12-20 | `CatalogueTest.lm1_narzo20_showsGemma4E2bLitertlmAndBonsai_hides8GbModels` (4 GiB and 3.6 GiB), Hub fetcher/parsing tests; screen `ui.models.ModelsActivity` (Settings → Models on this phone opens it directly; the older list only from its "Advanced" link). Phone test 1 (Narzo 20, 2026-12-21): Settings opened the older list; fixed. Upstream "Gemma 4 E2B Agent" fine-tune removed from the older list. Wording follows the chip: MediaTek says "Runs on the processor (CPU)", no Snapdragon NPU line (`ChipInfoTest`, Android 11 falls back to Build.HARDWARE `mt6768`). Phone test 2 (2026-12-21): Hub sizes far too small and non-chat models listed; now the whole tree is read, split files summed, helper files (mmproj, MTP/DFlash/DSpark/EAGLE drafts, tokenizers, vocoders) skipped, sizes checked against the parameter count in the name, only text-generation / image-text-to-text repos kept, one row per repo and quant (`CatalogueHubFixTest`) |
| LM-2 | built, unit-tested; needs phone test | 2026-12-20 | `ModelDownloaderTest` (progress, Range resume, SHA-256 check, cancel, delete, size/memory plan). Phone test 1 (2026-12-21): older screen said "0 B free" with 17 GB free (getUsableSpace of Linux's not-yet-made folder); now StatFs on the files folder, and the catalogue shows free space too (`PhoneTestFixesTest.lm2_*`) |
| LM-3 | built, unit-tested; needs phone test | 2026-12-20 | `LocalServerArgsTest`, `OpenAiShimTest`; "Use with agents" adds the service "Maya on this phone"; OpenCode run not tried yet |
| LM-4 | built (llama.cpp b12800 kept, LiteRT-LM 0.21.0 added); needs phone test | 2026-12-20 | see Engine decisions; `ConversationSplitTest` |
| LM-5 | built, unit-tested; needs phone test | 2026-12-20 | `ModelTestsTest` (store, badge per RAM size); "Test speed" records tokens/s and peak memory |
| LM-6 | built, unit-tested; needs phone test | 2026-12-20 | `OutsideServerTest` (address, /v1/models, key, errors); "Use your own server" card with Test and Add |
| VO-1 | todo | | |
| VO-2 | todo | | |
| VO-3 | todo | | |
| VO-4 | todo | | |
| VO-5 | built, unit-tested; needs phone test | 2026-12-20 | `CatalogueTest.vo5_narzo20_whisperTinyAndSherpaEnglishRecommended`; Voice models tab |

### Phone test 7 (Narzo 20, Android 11, 2026-12-21)

- **LM-3 / AG-1:** "Model on this phone" is now a service agents use with no sign-in. Each time a model starts in Maya's built-in server (127.0.0.1:8773, llama.cpp or LiteRT-LM), Maya saves the service (id `maya-local`, kept from "Use with agents") with that start's key and the running model, with its context size. Maya's Linux gets it like any service, and maya-run gives OpenCode a provider for it pointed at Maya's relay. The Free tab of Add a connection shows it (Ready while a model runs, else "Start a model"). OpenCode on Default uses it when a model runs and nothing else is connected (`DefaultAgentTest.ag1_phoneModel_*`); its chats are in lite mode, like "On this phone". With no model running, the relay answers in plain words. `PhoneModelProviderTest`.

### Phone test 4 (Narzo 20, Android 11, build 55ee899, 2026-12-21)

- **LM-3:** Start on a llama.cpp model failed with "The engine couldn't be downloaded: proot error: '/usr/bin/env' not found": the engine's fetch script runs in Maya's Linux, which a fresh install doesn't have. Start now sets up Maya's Linux first with the agents' own installer (Alpine about 4 MB, then bash, curl and binutils; about 15 MB shown), then downloads the engine (size shown), then loads the model, each step as a progress line. The engine itself still runs outside proot, through the system loader, as before. Failures are said in plain words per step (`EngineErrors`, `PhoneTest4FixesTest.lm3_*`) and logged with `Log.e("Maya", …)`.
- **LM-1:** a cached Hub list from an older run still showed a "models-moved" row. Cached entries now pass the same rules as a fresh fetch when read (`HfCatalogueFetcher.keepCached`, `PhoneTest4FixesTest.lm1_*`).
- **UX-6:** the "Models on this phone" switch only flipped when tapped dead centre. The switch now has its own touch area (full row height, at least 48 dp wide); the name still opens the page.
- **LM-4/LM-2:** the running model's Stop was pushed off a narrow screen (three buttons in one row). Buttons are now in two rows with Stop first, and the row says "Running on this phone". Delete asks "Delete <name>? This frees <size>." (the size counts the engine's cache in the model's folder), stops a running model first, and the row shows Download straight after (`PhoneTest4FixesTest.lm2_*`). No notification: the local server doesn't run in a foreground service.
- **LM-5:** "Try it" on the running model: a question box and Send; the answer streams in from 127.0.0.1:8773/v1/chat/completions with time to first word and words a second (`PhoneTest4FixesTest.lm5_*`).

### Phone test 8 (Narzo 20, Android 11, 4 GB, 2026-12-21)

- **LM-3:** OpenCode's tools and instructions need about 11K tokens but Bonsai 1.7B ran with 2,048 ("request (2168 tokens) exceeds the available context size (2048 tokens)"). `LocalServerArgs.pickContext` now picks the context from the model's size and the phone's RAM: 8,192 tokens on a 4 GB phone (16,384 under 9 GB, 32,768 above), or less, when the estimate (weights + KV cache + buffers) passes the 60% RAM rule or the free RAM plus a quarter; at least 2,048. Under 9 GB the KV cache is 8-bit with flash attention (`-ctk q8_0 -ctv q8_0 -fa on`). The model's row shows "Running on this phone · 8,192-token context"; the agents' service gets the same window. Tests: `ContextPickTest.lm3_*`.
- **LM-3 / AG-1:** a phone task on "Model on this phone" with less context than OpenCode needs (14,000) goes to Maya's own light helper (`lite.LiteAgent`): a prompt of about 300 tokens, the tools open app, read screen, tap, type, back, ask_ok (Maya's confirm card) and done, called inside Maya so Guard's cards come as for any agent. The chat says once: "This model is too small for OpenCode. Maya will use its own lighter helper." Tests: `LitePromptTest.ag1_*` (prompt under 1,500 tokens, a long task under 8,192, lenient JSON, the loop, Stop, a no).
- **LM-4:** LiteRT-LM (Gemma 4 E2B) is started with `maxNumTokens = 8192` (`EngineConfig`); if the engine refuses it, the model's default is used and the row shows no context.

### Phone test 9 (Narzo 20, Android 11, 4 GB, 2026-12-21)

- **AG-1 / LM-3:** the light helper on Bonsai 1.7B tapped "element 12" six times and failed, typed "test" into Calculator for an SMS task and said "Done." Now: one JSON object per reply in a plain action format (open_app, tap by id, tap_text by label, type, back, scroll, call, send_sms, whatsapp, done), read leniently (the first object in the text, other spellings, the action as its only key). Maya reads the screen after every action and gives the model a short numbered list, so ids always belong to the read a tap uses; a tap by id that fails is tried again at the item's centre (Maya's gesture), and a hidden item's clickable parent is tapped where it shows. done is checked: never success after a failed step (the model is told once, then the answer says what didn't work), never "sent" when nothing was sent or called, and an answer after phone actions says what the screen shows now. Tests: `LitePromptTest.ag1_*`, `LiteScreenTest.ag1_*`, `LiteAgentTest.ag1_*`.
- **AG-1 / UX-8:** the note "This model is too small for OpenCode…" showed 4.5 minutes late; it is now added under the user's message when the task starts.
- **LM-3 / LM-4:** the JSON-in-text format needs no tool calling, so a model on LiteRT-LM (Gemma 4 E2B) always uses the light helper; its row no longer says agents can't use it. "Model on this phone" uses whichever model runs; when none runs, the helper starts the larger downloaded model that fits the phone (`LiteRoute.pick`, `LiteBoot`). Contacts are read for a call or text by name (READ_CONTACTS, asked the first time). Tests: `LitePromptTest.lm3_pick_*`, `LitePromptTest.ag1_route_*`.

### Phone test 10 (Narzo 20, Gemma 4 E2B on LiteRT-LM, ~2.6 tokens/s, 2026-12-21)

- **AG-1 / AP-1:** Stop was ignored for over 30 s twice while the model wrote a step, and one run went on for minutes. Now Stop holds at once for every engine and agent (`run.RunStop`): the chat is marked stopped and is no longer "working"; the light helper's request is closed (llama-server ends its answer when its client goes) and LiteRT-LM's conversation is cancelled (`LiteRtBackend.cancel`, also when a streaming client goes); an agent on the phone's model has its answer cancelled too, and cloud/OpenCode agents are killed as before. Every phone tool of a stopped chat answers "DENIED: the user pressed Stop" (`Tools.call`, between `do_steps`), and a Guard card that waits is taken down within a second. A light run that doesn't let go is shown stopped after 3 s. Tests: `RunStopTest.ag1_*`, `LiteAgentTest.ag1_ap1_stop*`, `ag1_stopWhileACardWaits_*`, `ag1_stopClosesTheModelRequest_*`.
- **AG-1:** a stopped chat is never offered "Android closed Maya … Continue" (Stop clears its working mark), and Continue only carries on a cut-off chat on the user's tap (`RunStop.mayResume`). Test: `RunStopTest.ag1_noAutoResume_ofStoppedChats`.
- **LM-5 / UX-8:** a step of a model on this phone that takes over 2 minutes: once a run the chat says "This model is slow on this phone. Stop, or try an online model in Settings > Maya's brain." (`SlowModel`, `ChatHub.watch`). Test: `RunStopTest.lm5_*`.
