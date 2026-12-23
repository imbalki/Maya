# Maya

> Maya is built on an open-source Apache-2.0 Android agent app; see [NOTICE](NOTICE) and [docs/UPSTREAM.md](docs/UPSTREAM.md). Test builds come from this repo's GitHub Actions (artifact `maya-debug-apk`).

**A floating chat bubble that lets Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot or Pi use your Android phone.**

Type or say what you want, like "reply to Sam that I'm running late" or "add a Switch 2 to my Amazon cart". Maya reads the screen, taps and types to get it done, and asks you before anything is sent, posted, bought or deleted.

It runs inside the app, on your own plan: [Claude Code](https://docs.claude.com/en/docs/claude-code) with your Claude plan, Codex with your ChatGPT plan, Google's [Antigravity CLI](https://antigravity.google) with your Google account, xAI's [Grok Build](https://x.ai/build) with your Google or X account, [GitHub Copilot CLI](https://github.com/github/copilot-cli) with your GitHub Copilot plan (Copilot Free works too), [Pi](https://pi.dev) with the plan or API key you connect to it, [Hermes](https://github.com/NousResearch/hermes-agent) with your ChatGPT or Claude plan or an API key, or [OpenCode](https://opencode.ai) with its free models and no account at all. No PC, no adb, no root, and no API key needed (you can add keys for other services, such as DeepSeek or OpenRouter, and use them with Claude Code, Codex or OpenCode).

<p align="center"><a href="https://github.com/imbalki/maya/releases/latest/download/maya.apk"><b>Download the APK</b></a> · <a href="https://f-droid.org/packages/app.maya/">F-Droid</a> · <a href="https://imbalki.github.io/maya/">Website</a> · Android 11+, 64-bit</p>

<div align="center">

https://github.com/user-attachments/assets/d07936fc-4788-4ab5-a105-31b3e9aeba4f

<sub>Codex turns on the lights while OpenCode's free model adds a Switch 2 to the Amazon cart (real recordings, waiting sped up)</sub>
</div>

<table>
  <tr>
    <td width="33%" align="center"><img src="docs/screens/chats.jpg" alt="Chats with different agents"><br><sub>Chats with any agent</sub></td>
    <td width="33%" align="center"><img src="docs/screens/chat.jpg" alt="A chat with grouped tool calls"><br><sub>Tool calls fold into one line</sub></td>
    <td width="33%" align="center"><img src="docs/screens/settings.jpg" alt="Settings"><br><sub>Setup guide and themes</sub></td>
  </tr>
</table>

## What it can do

| | |
|---|---|
| **Uses your apps** | Messages, shopping, smart home, settings: anything on screen. Add instructions while it works. |
| **Asks first** | Approve, Deny or Change before anything is sent, posted, bought or deleted. |
| **Shows you how** | "Show me how to turn on dark mode": it points at each step and waits for your tap. |
| **Acts on notifications** | "When a customer asks on WhatsApp, reply with our opening hours", with your OK, a countdown you can stop, or right away. |
| **Voice** | Talk to it and have replies read aloud. |
| **Background mode** | The agent works in your apps on a screen of its own that you don't see, while you keep using your phone. Set up once with the phone's own Wireless debugging, no computer; watch it live in the chat. Optional: let it run `adb shell` commands on the phone, each one approved by you. |
| **Teams** | Several agents in one chat, each on its own agent and model ("Claude Code leads, Codex builds, Pi checks"): pick a shape (leader + workers, pipeline, doer + checker), and the chat's agent leads. Or just ask: "compare this on eBay, Amazon and AliExpress" and it adds members that each work in an app on a hidden screen of their own, at the same time. Each answers in the chat in its own colour; you see every member's screen in the team panel. |
| **Background browser** | Web pages in a browser inside Maya, without taking over your screen, even while the phone is locked. Watch and use it live in the chat; it marks what you need to do (sign in, a captcha) and never types your passwords. |
| **Routines** | "Save that as a routine": the steps of a task the agent did, run again in seconds from Settings, with blanks for what changes (a name, a time). Same checks and cards as the agent. |
| **On your computer** | Your chats, cards, files and the phone's screens in a browser on your computer, straight from the phone over Tailscale: no account, no server. Agents can also run commands on your computer over SSH, each one approved first. |
| **Files** | Browse Maya's Linux, upload files of any size from the phone or your computer, and take out what agents made. Give a chat a project folder to work in. |
| **Builds apps** | Turn on Linux tools in a chat and "make me a calculator app" builds a real APK on the phone; the GitHub version also installs it for you. |
| **Phone tools anywhere** | The same tools as a local MCP server for your own Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot or Pi sessions, or over stdio with [mcp-bridge](mcp-bridge) for clients that start servers as commands. |

<p align="center">
  <a href="docs/images/teams-setup.jpg"><img src="docs/images/teams-setup.jpg" alt="Setting up a team on one sheet: its shape, and each member's agent and model" width="250"></a>
  <a href="docs/images/teams-panel.jpg"><img src="docs/images/teams-panel.jpg" alt="The team panel: a leader and four workers, each on its own agent" width="250"></a>
  <a href="docs/images/teams-chat.jpg"><img src="docs/images/teams-chat.jpg" alt="A team chat: the team bar, four answers folded into one round, and the leader's reply" width="250"></a><br>
  <sub>A team: set it up on one sheet, see it in its shape, and work with it in the chat</sub>
</p>

<p align="center">
  <a href="docs/images/other-devices-card.png"><img src="docs/images/other-devices-card.png" alt="Maya's chats in a browser on a computer, with an approval card" width="640"></a><br>
  <sub>The same chats on your computer (Settings → Other devices)</sub>
</p>

> **Status: 2.6, early.** It works well day to day but has rough edges. Tested most on a OnePlus 12 (Android 16). Maya is an independent project, not made by or affiliated with Anthropic, OpenAI, Google, xAI or GitHub.

## How it works

```
Maya app / bubble ──► Maya's Linux (Alpine via proot): claude, codex, opencode, agy, grok, copilot or pi
        ▲                                                     │
        └──────────── streamed replies ◄──────────────────────┤
                                                              ▼
Maya accessibility service ◄──── MCP on 127.0.0.1 (phone tools)
```

Maya is a normal Android app with an accessibility service, the kind of permission screen readers use. The agent runs in a small Linux inside the app and uses Maya's phone tools (read the screen, tap, type, scroll, open apps) over a local MCP server. No adb or Wireless debugging, and it works without Wi-Fi.

## Setup

You need a 64-bit Android 11+ phone, plus a Claude, ChatGPT or Google account for those agents (Grok: a Google or X account; Copilot: a GitHub account; Pi: any plan or API key it supports). OpenCode's free models need no account.

1. **Install Maya:** [download maya.apk](https://github.com/imbalki/maya/releases/latest/download/maya.apk) and open it, or get it from [F-Droid](https://f-droid.org/packages/app.maya/). The APK updates itself; on F-Droid each version arrives a few days later, and F-Droid updates it for you. Both are the same app with the same signature, so you can switch between them without reinstalling. Maya also installs the apps it builds for you. (Google Play turned Maya down for production: its policy doesn't allow apps that use accessibility to carry out tasks.)
2. **Follow the setup guide** that opens on first launch: pick your agent, turn on the accessibility service, install and sign in, and try a first task.

**Install blocked or "Restricted setting"?** See [Setup in detail](docs/GUIDE.md#setup-in-detail).

## Local models

**On the phone itself:** Settings → Agents and models → Add a connection → **This phone**. Download Gemma 4 or Qwen3.5 (1.2–5.2 GB) and Maya runs it with llama.cpp on the phone's NPU (Snapdragon 8 Gen 2 and newer), GPU or CPU, offline. Chats with it use lite mode: a short prompt and a dozen phone tools, more when needed. On a OnePlus 12, Gemma 4 E2B on the NPU reads about 2,000 tokens/s and writes about 24/s: fine for simple requests like the battery or a timer, not reliable for long tasks.

**Qwen4 35B-A3B on the phone:** a much bigger model on Maya's own engine, which runs it on the phone's GPU and reads most of it from storage as it needs it. It can work through longer tasks offline, such as building and installing an app. It's a 31 GB download, tested only on a Snapdragon 8 Gen 3 with 16 GB of memory, where it reads about 41 tokens/s on average (50 at best) and writes 9 (13 at best). **[How to set it up](docs/QWEN4.md)**. (F-Droid's version of Maya comes without it.)

<p align="center">
  <a href="https://youtu.be/-6bVJiMW05o"><img src="docs/images/qwen4-offline.gif" alt="Qwen4 on the phone turns on airplane mode, then builds, installs and tests a dice app" width="320"></a><br>
  <sub>Qwen4 on the phone turns on airplane mode, then builds, installs and tests an app. Waiting sped up, as marked: <a href="https://youtu.be/-6bVJiMW05o">the uncut version</a></sub>
</p>

**On your computer:** Run the model on your own computer and nothing goes to an AI company. Start [Ollama](https://ollama.com), LM Studio or llama.cpp's server on a PC (for Ollama, set `OLLAMA_HOST=0.0.0.0` and a context of at least 48k tokens, e.g. `OLLAMA_CONTEXT_LENGTH=49152`; OpenCode keeps a big part of the context free for the answer, and with less it fails before the first one). In Maya, pick **Local model** in the setup guide (Settings → the setup card → *Open the step-by-step guide* opens it again later): it sets up OpenCode, asks for your server and makes it the default for OpenCode's chats. Or add it by hand: Settings → Agents and models → Add a connection → **Servers**, then **Ollama**, **LM Studio** or **llama.cpp** for a sheet with its usual address filled in (**Add a server** opens the same sheet; its Service menu switches to another). Either way, put the PC's address on your Wi-Fi instead of `localhost` and leave the key empty. Plain `http://` works on your own network and over Tailscale.

What to expect, from tests on an RTX 2060 Super (8 GB): Qwen3 8B and Qwen3 4B handle simple one-step requests, like the battery level or the phone's status. Multi-step tasks on the screen are another matter: in a calculator test the 4B tapped the wrong buttons and then said it had worked. For real tasks, use a bigger model that's good at tool calling. The first answer of a chat takes longest, since the model first reads about 13k tokens of instructions and tool descriptions.

## Updating

Install the new APK over the old one: chats, settings and sign-ins stay (don't uninstall first). You can also ask Maya to *"update yourself"*, or let [Obtainium](https://obtainium.imranr.dev) or F-Droid do it ([how](docs/GUIDE.md#updating)).

## Security

An accessibility service is powerful, so please read this.

- **Local only.** The phone tools listen on `127.0.0.1` with a random per-install token.
- **Maya enforces the approvals, not the agent.** Messaging, shopping and money apps start on a hard limit: Maya itself stops on buttons like Send, Pay and Delete until you OK them.
- **Prompt injection is the main risk.** A message or web page could try to give the agent orders. On-screen text is treated as content, and the approval card is the backstop, so read it.
- **No passwords.** Maya never types passwords, codes or payment details; it hands those to you.
- **What leaves the phone:** only what the agent sends to its provider (Anthropic, OpenAI, Google, xAI, OpenCode's service or the provider you connected) to answer you.

More in [Security in detail](docs/GUIDE.md#security-in-detail). Found a problem? Please open a private security advisory instead of a public issue.

## FAQ

**What does it cost?** Maya is free. The agent uses your plan's limits, or nothing at all with OpenCode's free models (no account) or Antigravity's free plan (Google account).

**iPhone?** No. iOS doesn't let apps operate other apps.

**Which phones?** 64-bit Android 11 or newer. On some brands, set Maya's battery use to *Unrestricted*.

**Does it need a computer, adb or root?** No.

## Learn more

- [User guide](docs/GUIDE.md): chats, models, voice, notification rules, the bubble, Remote Control, SSH and Linux tools
- [Benchmark](benchmark/README.md): which model uses a phone best
- [Privacy policy](docs/PRIVACY.md)


## Contributing

Bug reports, ideas, translation fixes and code are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). For code, start with an issue. If Maya is useful to you, a ⭐ helps other people find it.

## For developers

```
git clone --recurse-submodules https://github.com/imbalki/maya.git
./gradlew assembleRelease     # Android Studio / Gradle
./build.sh                    # on the phone in Termux, no Gradle → build/maya-release.apk
```

proot and libandroid-shmem are git submodules in `third_party/` (`git submodule update --init` in an existing clone). `build.sh` needs `pkg install openjdk-17 aapt2 d8 apksigner python clang make` and android.jar from platform-36 at `~/android-sdk/android-36/android.jar`. It creates a signing key at `~/.maya-keys/release.jks` on first run: back it up, since updates must be signed with the same key. Gradle release signing reads `MAYA_KEYSTORE` and `MAYA_KEYSTORE_PASSWORD` (optionally `MAYA_KEY_ALIAS`, `MAYA_KEY_PASSWORD`). The version lives in `BuildInfo.java`, and the project layout is in [CONTRIBUTING.md](CONTRIBUTING.md#project-layout).

## License

[Apache-2.0](LICENSE). Geist fonts: SIL Open Font License. Icons: Material Symbols (Apache-2.0). Bundled proot (GPL-2.0), talloc (LGPL-3.0) and libandroid-shmem (BSD-3-Clause): see [third_party](third_party/README.md) for licences and source.
