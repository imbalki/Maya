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
- Service: the chat's own online model when Maya holds its key; else Settings → Quick helper's model; else the OpenRouter key with a fast, cheap, non-reasoning model (`QuickModels`: `google/gemini-2.5-flash-lite`, else the next one OpenRouter still lists). OpenCode Go's key stays only in OpenCode's store, so Go chats use the OpenRouter key.
- The chat says which helper works: "Maya's quick helper is doing this. Tap to use OpenCode instead." (and the reverse), as a tappable note when the helper changes; the tap pins the chat (`ChatHub.pinHelper`). Status line: "Maya's quick helper is working…".
- The prompt for online models (`LitePrompt.SYSTEM_CLOUD`) keeps the one-JSON-action protocol, allows a short "plan" field, open_url, a Markdown table for comparisons, more of the screen (6,000 characters) and 14 steps of memory; up to 40 steps a run.
- Timing lines in the log (tag `Maya`, `timing: …`): send → request sent, request → first token, token → action done, per step, and the run's total (`LiteClock`).
- Tests: `QuickRouteTest.ag1_*` ("open YouTube", "call big friend", "compare RAM prices" → quick helper; "build a widget app" → OpenCode; pins; service and model choice), `CloudModelTest.ag1_*` (stream parsing, errors in plain words, timing lines). Status: built, unit-tested; needs phone test.
