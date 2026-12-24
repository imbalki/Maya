# Maya v1: the plan

**Status:** approved by the owner on 24 December 2026. The designs are still being reviewed: pieces that build a screen wait until the owner approves that screen.

## 1. The plan in plain English

**What v1 is:** an Android helper you talk to in English, Hindi or Tamil, or a mix. You ask, and it does the task on your phone. It can finish a whole task alone, or move through the screen as you talk. It stops before contacting someone new, posting in public, paying or deleting. It is for busy people who aren't technical first, and older people too. Anyone can use it. It starts on a free AI with no account, and people can add their own later.

**How we get there:** Buddy already does the hard part, so we keep it. We fix safety first, then add Indian-language voice, calls and shopping help, and replace all of Buddy's screens with simpler ones.

**What I found:**

1. **Some safety gaps need closing before more phone tests.** The worst: a command could place a call with no contact card. It needs three settings that are off in a new install: background mode, phone commands, and Linux tools in that chat.
2. **The WhatsApp "can't tell who" bug has a different cause than we thought.** Maya did read the name, but WhatsApp had cut it short with "…", and Maya rightly didn't trust half a name.
3. **OpenRouter sign-in is mostly written.** It can't work on first run until Maya has screen access, and I found no record of it being tested.
4. **Free AI with no account already works in the code, but our own rule blocks it.** Maya refuses to chat until there is an OpenRouter model. That rule must go.
5. **Hindi and Tamil need real work.** Maya currently refuses several normal ways of asking for a call in both languages.
6. **Setup is now a main risk.** A new user must get past several Android warnings and a 230 MB download. Section 8 cuts this down.
7. **Google Play would need a reduced Maya.** Google does not allow this kind of screen control for a general assistant.

8. **New screens for everything make Buddy's updates harder to take.** Most of Buddy's recent changes touched a screen. Section 4 says how we limit that.

**What I need from you:** your approval. No plan questions are left. You try the everyday screens in Build 2, before the Advanced ones are built (section 10).

## 2. What v1 includes

| Area | In v1 | Not in v1 |
|---|---|---|
| Ways of working | **Autonomous:** you ask once and Maya finishes it. **Voice guided:** you keep talking and Maya moves through the screen as you speak. Both do the tapping; you step in only for approvals and payment | |
| **Any app** | **The heart of Maya.** Open any app on the phone and do things in it: tap, type, scroll, search, read the screen, copy from one app to another, change a setting, set an alarm, play something. Not a fixed list of apps or tasks. This is Buddy's own strength; every change must keep it working | Banking logins, passwords and codes; screens an app blocks |
| Approvals | Once, Always, Not now, Type my own answer. **One fixed set of rules:** paying, deleting, new contacts and public posts always ask. Contacts marked Always go through | The "Fewer checks while testing" switch |
| Languages | English, Hindi, Tamil, mixed speech | Others Buddy already has stay as they are |
| Voice | Tap to talk first. Live voice for everyone, with or without an account. "Hey Maya" if tests show it is reliable | Bolna |
| Speech services | Sarvam, called straight from the app; Whisper and other OpenRouter speech; Whisper on the phone. The phone's own voice works from the start with no key | |
| AI | OpenCode on its free models by default. People can add OpenRouter, OpenCode Go, Kilo Code or another provider. Buddy's other AI workers stay for those who pick them | A second AI worker built by us, a separate planner |
| Accounts | None needed to start. Own accounts are optional, by sign-in where offered | A shared key, or the owner paying for others |
| Permissions | Contacts, calling and texts, each asked for only when a task first needs it | Asking for everything at setup |
| Offline | Small models through llama.cpp and Google's LiteRT, with a guide to what suits the phone | A promise that they can do every task |
| Calls | Place calls; offer to text back a caller | Talking to callers (v2) |
| Shopping | Compare store apps on the phone, offer a Play Store link for a missing one, otherwise use the web. How far it goes depends on what you asked. **You pay** | Maya paying |
| Phones | Android 13 and newer, tested on the Samsung S23 FE | |
| Release | Full version installed from a file, for anyone, with updates | Smaller Play Store version |

**Home** is voice first, with chat and small task cards. First run offers three styles. **Every Buddy screen is redesigned,** Advanced ones included. The UI UX agent draws them, and **you approve the mockups before we build them**.

## 3. How the parts fit

```
You speak, type or tap
   -> Voice (Sarvam / OpenRouter / phone) turns speech into text
   -> Chat (Buddy)
   -> OpenCode, using the AI you chose
   -> Maya's phone and browser tools
   -> Safety check: new contact? public post? paying? deleting? -> card -> you decide
   -> The app on your phone
   -> Maya shows and says the result
```

- **One worker only.** Both live voices pass what you say to the same chat and the same AI worker.
- **The two ways of working share everything.** In both, Maya does the tapping. In voice guided, each thing you say is acted on straight away, and you can correct it as it goes. You touch the phone only for approvals and payment.
- **The safety check sits in the app, not in the AI,** so the AI cannot talk its way past it.

## 4. Reused, changed and new

Java files are in `app/src/main/java/app/maya/`. **(new)** does not exist yet. **(screens-wip)** exists only on that branch, which does not compile yet.

| Part | Reused as is | Changed | New |
|---|---|---|---|
| AI and chat | `Linux.java`, `McpServer.java`, `Models.java`, `Limits.java` | `OpenRouterSetup.java`, `OpenRouterAuth.java`, `Account.java`, `Auto.java`, `ChatHub.java`, `Providers.java`, `Relay.java` | `KiloAuth.java`, `ProvidersActivity.java` (both new) |
| Safety | `Reviewer.java`, `TakeOver.java` | `Tools.java`, `SendRules.java`, `Guard.java`, `SafetyMode.java`, `BrowserTools.java`, `ApprovalRules.java` (screens-wip), `CodexLive.java` (one check) | `ContactNames.java`, `VoiceAnswers.java`, `MayaCards.java` (all new) |
| Phone actions | `PhoneTools.java`, `GalleryAttach.java` | `NotificationWatcher.java`, `linux/system-prompt.md` | `ScreenshotFile.java`, `PlaceCall.java`, `TextBack.java`, `StoreLinks.java` (all new) |
| Voice | `CodexLive.java` (how it talks and works), `EndOfSpeech.java`, `MicServer.java`, `SpeechPieces.java` | `Voice.java`, `VoiceBar.java`, `native/stt.c` | `SarvamSpeech.java`, `OpenRouterSpeech.java`, `WhisperPhone.java`, `LiveTalk.java`, `WakeWord.java` (all new) |
| Offline | `Lite.java` | `OnPhone.java`, `OnPhonePanel.java` | `LiteRtEngine.java` (new) |
| Release and help | | `Updates.java`, `CheckActivity.java`, `app/build.gradle.kts`, `docs/PRIVACY.md` | `release.yml` (new) |
| Screens | The classes behind Buddy's screens. The old screen files stay but are not shown | `Bubble.java`: hooks to draw Maya's bubble and cards. `AndroidManifest.xml`: points old screens to new ones | `MayaLook.java` (colours, fonts, buttons), `MayaChats.java` (link to the chat), and one new file per screen (all new) |
| Ready on screens-wip | | | `MayaSettings.java`, `PlainWords.java`, `strings_maya_settings.xml` (all screens-wip) |

**Staying mergeable with Buddy:** new work goes in new files. Changes to Buddy's files stay to a line or two that calls ours.

### Redesigning every screen

All of Buddy's screens are redesigned. UI UX has drawn 78 phone screens, and section 10 gives each one to an engineer.

**What it costs.** Buddy's screens are about 20,000 lines of code, plus the bubble and chat panels. 59 of Buddy's last 100 changes (since mid-October) touched a screen or the bubble. So:

- Fixes to Buddy's inner workings still reach us through a normal merge.
- **A new button or fix on a Buddy screen will not show in Maya until we build it into ours.** This is lasting work with every Buddy update.
- The bubble and the chat are the hardest, because Buddy mixes drawing and working code in the same files.

**How we limit it:**

1. **New screens call the same Buddy classes.** They hold no copy of Buddy's logic. Chat screens go through one small file, `MayaChats.java` (new), so a Buddy change there is fixed once.
2. **Buddy's screen files stay in place, almost unedited,** so they keep merging. The one planned edit is to the problem report in `CheckActivity.java`. Some hold code that other parts still use, so they can't be deleted.
3. **Users can't reach the old screens.** The app's manifest (its list of screens) points each old screen's name to the new one. Buddy's own links and notifications then open Maya's screen, with no edits to Buddy's Java files. **Not proven yet:** piece S0 tries this on one screen first. If it fails, we add one line to each old screen that opens the new one.
4. **A CI check** fails if any old screen can still be opened, or if Buddy adds a screen we haven't placed.
5. **After each Buddy merge,** the Reviewer lists what changed on Buddy's screens. We bring over what users need and skip the rest.

**Two of Buddy's 35 are not really screens.** `PhoneToolActivity.java` and `ShortcutActivity.java` are see-through helpers, for example for taking a photo. The design list gives them new places, but the helpers themselves must stay and keep working.

**Fonts can be bundled.** The designs use Baloo 2, Baloo Thambi 2, Mukta and Mukta Malar. All four use the SIL Open Font License, which allows this if we include the licence text. Two weights of each would add roughly 2 to 3 MB.

**For UI UX to add or correct** before the piece that needs it:

| What | Why | Piece |
|---|---|---|
| Cards for deleting and for a public post, and the "please tap" message in live voice | New rules, not drawn | S5 |
| Holding the bubble, and pausing when you take over | Buddy has them; not drawn | S6 |
| Pasting a key | Not drawn | E5, E6 |
| "Report a problem" and the short privacy note | New, not drawn | N4 |
| The browser's live view | Buddy has it; not drawn | N13 |
| The Add menu says "Maya points, you tap" | You decided that Maya does the moving | N2 |
| The "always stops for" lists leave out public posts | New rule | N3, N4, N8, S11 |
| About says "maya" in lower case | Should be "Maya" | N4 |

## 5. The "Fix first" bugs

I read the code and the saved notes from test run 31. I did not repeat the tests.

| Bug | Cause | Sure? | Fix |
|---|---|---|---|
| **SMS sent with no contact card** | Maya asks only if the tapped button, its parent or its direct children look like "send". If not, the tap goes through silently (`mayaGate` in `Tools.java`) | **Confirmed:** the silent path. **Guess:** why this button wasn't recognised. The "record a voice message" label was read *after* the tap, so it may be what Send turned into | In SMS and WhatsApp, treat the button beside a filled message box as Send. If unsure, ask. Log what the button said *before* the tap |
| **WhatsApp card "can't tell who", no Always** | The title was read, but shortened with "…". `SendRules.vague()` rejects shortened names | **Confirmed** from code and the saved chat. This corrects CLAUDE.md | Get the full name from contacts or the chat's info page. Never match on part of a name. If still unsure, ask without Always |
| **Old Always choices lost** | Old Maya saved them in `contact_choices.txt`. The new one reads `contact_rules.tsv`, and nothing converts them | **Confirmed.** The old format is on `main`, in `ContactRuleFile.kt` | Start fresh. Nothing to build |
| **No "this time only" on a new app's card** | `firstUse` in `Tools.java` offers only Hard and Trust, and saves both | **Confirmed** | Drop this card, because fixed rules replace it. Levels per app stay under Advanced, in App rules |
| **Screenshot can't be cropped or shared** | `picture()` in `Tools.java` shows the picture to the AI but saves no file | **Confirmed** | `ScreenshotFile.java` (new): crop, save to the gallery, share to a chosen app through the normal contact check |

**Also seen in run 31:**

- **Keep says "Empty note" after typing.** Cause unknown. My guess is that Keep reports old text to Android. Retest on the S23 FE, then check the picture if it still happens.
- **"maya" in lower case.** Confirmed: it is typed that way in `SetupActivity.java`. Maya's new screens replace it.

## 6. Safety gaps not in CLAUDE.md

All were found by reading the code; none was tried on a phone. **Fix all of these before the next phone test run, except two:** call wording, which makes Maya refuse calls rather than place them, and notification rules, which stay off until fixed.

| Gap | Effect | Fix |
|---|---|---|
| Commands skip the contact card (`phoneShell` in `Tools.java`) | A command could place a call or send a text with no card. See the settings below | Always ask before any phone command, and refuse ones that call or send. A block list alone can be got around |
| Self-protection uses Maya's old app name | A command could stop Maya itself | Use the real app name |
| Swipes get no payment check | "Slide to pay" would show no card | Check what is under the swipe |
| Call wording is matched by a word list (`asksCall` in `SendRules.java`) | Maya refuses "फोन लगाओ", "फ़ोन कीजिए", "அழைக்கவும்", "போன் பண்ணு" and "phone lagao" | A proper "place call" tool with a card, not a longer word list |
| Tamil is thin in the safety words | `Guard.java` has none; `SafetyMode.java` has Tamil for paying but not deleting | Add Tamil and Hindi words, checked by a fluent speaker |
| Maya's browser uses Buddy's own checks | A site on the "allow" list could skip a payment card | Payment and delete always ask, in the browser too |
| Public posts have no rule of their own | "Post" and "publish" are only words in Buddy's own button list, in `Guard.java` | Always ask, with no Always answer. See below |
| Automatic notification rules skip the contact card | They use Buddy's reply approval instead | Use the same contact check everywhere. Must be done before "text back" |

**Exactly when a command runs without a card:**

| Setting | New install | Needed for the gap? |
|---|---|---|
| Background mode, set up by pairing | Off | Yes |
| Phone commands | Off | Yes |
| Linux tools, in that chat | Off | Yes |
| Fewer checks while testing | **On** | It widens the gap |
| Ask before each phone command | **On** | Ignored while Fewer checks is on |

With all of these as shown but the first three turned on, only delete commands and commands from another computer ask. If Fewer checks is off, "Ask before each phone command" works, but a user can still turn that off.

**Removing Fewer checks takes care.** Just switching it off brings back Buddy's own, longer set of questions. The Senior Engineer must replace both with the one fixed set, and remove the row from Settings.

### Public posts always ask

A public post is anything strangers or many people can see: a social media post, story or status, a comment, or a review. Maya shows the text and where it will go, and asks every time. There is no Always answer. In social apps, if Maya isn't sure what a button does, it asks. A message to one person or a private group follows the contact rules instead. Post buttons that are only a picture are the hard case, so they get their own tests.

### What a spoken "yes" can approve

| Card | Spoken "yes" | Tap |
|---|---|---|
| Send a message or mail, or place a call | Yes, this once | Yes |
| Save **Always** for a contact | No | Yes |
| Delete, public post, phone command, anything unclear | No. Maya says "Please tap to confirm" | Yes |
| Payment | No | Maya never pays. You pay in the store app |

A spoken "no" always works, on every card. Ordinary questions, such as "which size?", can be answered aloud.

**Why this covers both live voices.** The rule sits with Maya's cards, not in the voice. Each card records what it is for, and each answer says whether it was spoken or tapped. A card refuses a spoken yes unless it is for a message, mail or call.

**What changes for Buddy's live voice.** Today it answers cards through the same path as a tap, so a card can't tell them apart. We add one check in `CodexLive.java`, at the point where a spoken answer meets a card, which asks `VoiceAnswers.java` (new). Its voice, listening, turn-taking and tasks stay as they are. Without this check it would say "Approved" when the card had refused. It must also learn "yes", "no" and "once" in Tamil, and "once" in Hindi. That list goes in our new file.

## 7. Sign-in, keys and safe storage

### The free default

**On first run:** once OpenCode is installed, Maya is ready. No account and no sign-in.

**Before the first task, one plain sentence:** "Maya's free AI sees your messages and your screen while it works, and some free models may keep this to improve themselves." Beside it: **Use my own account**.

**Which free model:** Buddy picks Big Pickle, because it answers quickly. I suggest DeepSeek V4.1 Flash Free first.

| On OpenCode's list, 24 December 2026 | Sees pictures | Can use tools | Keeps what you send |
|---|---|---|---|
| DeepSeek V4.1 Flash Free | Yes | Yes | No, says OpenCode |
| Hy4 Flash Free | Yes | Yes | No, says OpenCode |
| Big Pickle (Buddy's pick) | No | Yes | May be used to improve the model |

Run 31 used DeepSeek V4.1 Flash through OpenRouter. **Unproven:** whether the free version does phone tasks as well, how fast it is, and its daily limit. We test this early, because every new user depends on it.

The list changes often. Maya reads the live list and keeps a short approved list of models that see pictures, use tools and don't keep data. Any other model counts as "may keep what you send".

**When the free model fails:**

| What happened | What Maya does |
|---|---|
| Busy | Tries another approved free model, and says so in the chat |
| Used up | Says so. Offers **Try later** or **Use my own account** |
| Gone from the list | Moves to another approved one, and says so |
| Only models that may keep data are left | Asks first |
| Nothing free is left | Stops and offers the same two choices |

**Never a paid AI without asking.** Buddy's `Auto.java` and `Limits.java` already spot limits and move between free models, so we build on them. One trap: if someone is signed in to OpenCode and no model is named, OpenCode may choose one that costs money. So the old rule in `OpenRouterSetup.java` ("no OpenRouter model, no chat") becomes: **always name the model, and stop if there isn't one.**

### Adding your own account

One simple list: name, one short line, Sign in. "Paste a key" is tucked away.

| Provider | How you connect | Handled by |
|---|---|---|
| OpenRouter | Browser sign-in, or a key | `OpenRouterAuth.java` |
| OpenCode and OpenCode Go | Sign-in with a code, or a key | `Account.java`, `SignInActivity.java`, `OpenCodeGo.java` |
| Kilo Code | Not in Maya yet. It offers a browser sign-in | `KiloAuth.java` (new) |
| Claude, ChatGPT, Google, Grok, GitHub Copilot, Mistral, Meta | Sign-in, each running in its own AI worker, which is another download | `Account.java`, `SignInActivity.java` |
| Pi and Hermes | A plan or key added inside them | `Account.java`, `PiSignIn.java` |
| OpenAI, Anthropic, Google AI Studio, DeepSeek, Mistral, xAI, Groq, Cerebras, AI/ML API | A key | `Providers.java`, `ServiceEditor.java` |
| Your own server | Its address | `Providers.java` |

**What needs fixing:**

- **OpenRouter:** the sign-in needs Maya's screen access first, and returns to the wrong screen. Make it work without either problem.
- **How sign-in opens:** a browser page inside Maya, or the phone's own browser. Maya never sees the password.
- **After sign-in:** ask before making the new account the default, and show prices where the provider gives them.
- **None of these sign-ins is known to be tested on a phone in this project.**

**Kilo Code** is both an AI worker (like OpenCode) and a model service. **The smallest way to add it is as a model service inside OpenCode,** the way OpenRouter works now. Its docs describe a sign-in for outside apps with no review step, including one that returns to the phone itself. The main extra work is that its sign-in passes expire quickly, so Maya must renew them. **Not confirmed:** that the sign-in works from Maya on a phone, or that its service works with OpenCode through `Relay.java`. Its separate AI worker is not needed for v1.

### Where keys are kept

| Key | Kept | Safe? |
|---|---|---|
| OpenRouter, and later Kilo Code and Sarvam | `Secrets.java`: encrypted, with the lock held by Android | Yes. `Relay.java` adds the OpenRouter key on the way out, so the AI's Linux never sees it. Kilo Code would work the same way. Sarvam is called by the app and also stays out |
| OpenCode Go | `opencode.db`, inside Maya's Linux, **as plain text** | **Weaker.** Other apps can't read it, but the AI worker could. OpenCode itself stores it this way |

**Rules for v1:**

- No key goes in the code, builds, logs, screenshots or backups. Backups already leave keys out.
- For Go, try passing the key through `Relay.java` like the others. **ASSUMPTION:** this works with a pasted Go key; it may not with account sign-in. If not, tell the user plainly and offer Sign out.
- **No shared key is built into the app:** anyone with the file could take it.
- For our tests, you type your keys into the phone yourself.
- Unencrypted web traffic is allowed app-wide today. Limit it to the phone itself, if Buddy's local services still work.

## 8. Setup, updates, privacy and help

### What a new user does today

Buddy's guide says setup takes about 5 minutes. We have not timed it.

| Step | What the person faces | In v1 |
|---|---|---|
| 1. Get the file | Download it, then allow the browser to install apps | One short web page with pictures. **Can't be removed** |
| 2. Get past warnings | Play Protect may warn or block. Samsung's Auto Blocker stops such installs when it is on. Google's new maker checks are coming | Clear pictures for Samsung. You register with Google before the public release, which helps with its check. **Can't be removed** |
| 3. Welcome and choices | Pick an AI worker, and how much it should ask | **Remove both.** OpenCode and the fixed rules are set |
| 4. Let Maya see and tap | Turn on accessibility. Android greys it out for apps installed from a file: App info → ⋮ → Allow restricted settings, then try again | **Can't be removed.** Buddy already has these instructions. Add pictures, and bring the person back to the right step |
| 5. Download | About **230 MB** (Linux, Node.js and OpenCode), with about **1 GB** free | Start right after the welcome, in the background. Wi-Fi unless they agree otherwise. Carry on if interrupted |
| 6. AI | Today, an OpenRouter key or sign-in is required | **Remove.** "Maya is ready, free", the one-sentence privacy note, one main button, and a quiet "Use my own account" link |
| 7. Keep it running | Allow Maya to run in the background | One tap, with Samsung's extra battery setting explained |
| 8. First task | Try a ready-made request | Keep. It fills the box and the person sends it |

**Microphone** is asked for on the first tap to talk. **Contacts, calling, texts and notification access** wait until a task needs them. The browser's own download, about 300 MB, waits until first used.

### Speech on first run

**Yes, speech should work with no sign-in at all.**

1. **From the start:** the phone's own voice. Buddy already uses it by default and it needs no key. We add Hindi and Tamil to its list. It may be weaker on mixed speech, and on most phones the sound goes to Google.
2. **If they add OpenRouter:** offer Whisper on the same account, with no second sign-in. It uses their credit. This depends on the test in section 9.
3. **For the best Indian-language speech:** add a Sarvam key later, from Settings. I have not found a browser sign-in for Sarvam, so this means pasting a key. It is never required.

### What exists, and what we must add

| Need | Already in Buddy | To add |
|---|---|---|
| **Private signing key** | The build can use one if given (`app/build.gradle.kts`) | Make the key. You keep it with a backup, and GitHub holds a protected copy for builds. **If it is lost, nobody can update.** Phones with today's test build must remove it once, which erases its chats |
| **Updates** | `Updates.java` checks this project's GitHub releases daily, tells the user, and opens Android's installer. Android refuses a file signed with another key | A build job that makes signed releases, `release.yml` (new). There is no release today, so the check finds nothing |
| **Privacy note** | `docs/PRIVACY.md`, detailed but long | A one-screen version in three languages. Correct the old text: it names Buddy's author and support address, and leaves out OpenRouter, Kilo Code, Sarvam and the fixed rules |
| **Problem reports** | `CheckActivity.java` tests Maya and makes a report with versions and results only, not chats or screens. The user sees it before sending | A plain "Report a problem" button in Settings. It writes an email to Maya's support address, which the person sends. Today it opens GitHub, which needs an account and suggests a chat screenshot. Add a check that keys, names and numbers never get in |

**What the privacy note will say:**

| Sent to | What |
|---|---|
| The AI in use (OpenCode's free one, or your own provider, and the company running the model) | Your request, attachments, and what is on screen while Maya works |
| Your speech service (phone, OpenRouter or Sarvam) | Your voice when you talk to Maya |
| GitHub and other download sites | Requests for updates and downloads, not your chats |
| The people who make Maya | Nothing, unless you send a report |

## 9. Voice, offline models and shopping

**Tap to talk.** Your speech goes to the chosen service, and the words appear so you can correct them.

- Sarvam's docs list a mixed-language mode and a 30-second limit per request. Longer speech must be split.
- OpenRouter lists Whisper, so one OpenRouter key could cover both AI and speech. Its docs disagree on how to send the audio, so test that first.
- I did not check Sarvam's *speaking* voice. Until then, use the phone's own Hindi and Tamil voices.

**Live voice.** There are two, and Maya picks the one that fits:

| | Buddy's (`CodexLive.java`) | Maya's (`LiveTalk.java`, new) |
|---|---|---|
| **For** | People signed in with a ChatGPT plan | Everyone else |
| **Speech** | ChatGPT's | Sarvam or OpenRouter if added, otherwise the phone's own voice |
| **Account needed** | Yes | **No** |
| **Changes** | None to how it talks and works | New |

Both follow the same spoken-yes rule (section 6). **Unproven:** how natural live voice feels with the phone's own voice, above all in mixed speech. Many phones pause between turns, so it may feel slower than Buddy's.

**Whisper on the phone.** Buddy already runs one speech model on the phone (`Parakeet.java`), so we extend that part to load Whisper. Mika's comments describe its own version as slow. Hindi, Tamil and mixed speech must be tested before we recommend it over online speech.

**"Hey Maya".** Possible, but it goes last and is off by default, because it keeps the microphone listening.

- The word is detected on the phone; nothing is sent until it is heard.
- Open-source options exist. openWakeWord's code is free to use, but its ready-made models are non-commercial, so we would need our own "Hey Maya" model.
- **Unproven:** battery use, false triggers, and whether Samsung lets it run with the screen off. If it fails, v1 ships without it.

**Offline models.** Maya will support two engines:

- **llama.cpp**, for .gguf models. Buddy has it today, for OpenCode chats only and with a smaller set of tools.
- **LiteRT**, Google's engine, for .litertlm models. Buddy does not have it. Google's docs list Gemma and some Qwen models with Android support. We must build the link between it and OpenCode, and prove that link works.

**On the latest Qwen:** the only open Qwen4 I found is the 35B, a download of about 31 GB in Buddy's list, too big for this phone. The newest phone-sized ones I found are Qwen3.5 2B and 4B, and Buddy already uses compressed (quantised) versions. New small ones can be added when they come out.

**The model screen** reads the phone's memory and free space, marks one model "Best for this phone", and warns about ones that are too big. Each entry shows its name, a two-line bio, what it is good at, download size and languages.

| Model | Download | Draft bio | On an 8 GB phone |
|---|---|---|---|
| Bonsai 2 2B | about 0.5 GB | Smallest. To be tried for quick, simple requests | Fits easily. Not in Buddy's list yet |
| Qwen3.5 2B | 1.2 GB | Small all-rounder | Fits. **Start testing here** |
| Bonsai 2 4B | about 1.2 GB | Larger Bonsai, still a small download | Fits. Not in Buddy's list yet |
| Qwen3.5 4B | 2.6 GB | Likely stronger than the 2B, but slower | Should fit |
| Gemma 4 E2B | 3.3 GB | Google's small model; try on both engines | Should fit, with less room to spare |
| Gemma 4 E4B | 5.2 GB | Google's larger small model | Likely too tight |

"Best for this phone" will come from our S23 FE results, not from the makers' claims.

**Unproven for all of them:** speed on the S23 FE, finishing phone tasks, and Hindi or Tamil quality. Some S23 FE units have a Samsung chip, and Buddy's faster path is only for Snapdragon. Offline stays "experimental" unless it passes tests. It never takes over silently.

**Doing things in any app.** Shopping, calls and messages are examples, not the limit. Buddy's phone tools (`open_app`, `tap`, `type_text`, `scroll`, `swipe`, `read_screen` in `Tools.java`) already do this for whatever app is open, guided by the AI and not by steps written per app. We keep that, and never replace it with a list of supported apps. QA checks it in every build.

**Shopping.** How far Maya goes depends on what you asked.

- **Asked to compare:** Maya compares, shows the result with links, then asks whether to add one to the cart. It adds only after a yes.
- **Asked to add to the cart or buy:** Maya does that, and fills in the delivery address and time too.
- **Always:** Maya stops at payment. You pay.

If a store app is missing, Maya asks the first time: download the app, or use the browser? It remembers the answer. For the app, it searches the Play Store and opens the right page, and you tap Install.

This is written as instructions for the AI, not as fixed steps per store.

**Text back.** Maya notices a missed call and offers to text the caller. Nothing is sent without approval, unless that contact is marked Always.

## 10. Work split

**The team:** Senior Engineer (**S**), Software Engineer (**E**) and Sonnet Worker (**N**). The Reviewer checks every piece before it is merged. QA tests every build.

- **Each file has one owner.** Anyone else asks the owner for a change.
- **The Sonnet Worker writes only new files,** from approved designs, and never edits Buddy's code, safety code or sign-in code.
- **Screens are named as in the design folder.** Each piece builds only screens you have approved.
- **Size** is 1 (small) to 3 (large). It is my estimate, not a measured time.

| | Senior Engineer | Software Engineer | Sonnet Worker |
|---|---|---|---|
| **Main job** | Safety, calls, cards, bubble, releases | AI, accounts, voice, offline, chat | Most screens, text in three languages |
| **Pieces** | 13 | 13 | 14 |
| **Total size** | 29 | 31 | 30 |
| **Designed screens** | 18 | 9 | 51 |

### Who owns which files

| Owner | Files |
|---|---|
| **Senior Engineer** | `AndroidManifest.xml`, `app/build.gradle.kts`, `Tools.java`, `SendRules.java`, `Guard.java`, `SafetyMode.java`, `ApprovalRules.java`, `BrowserTools.java`, `NotificationWatcher.java`, `Bubble.java`, `CodexLive.java` (one check only), `CheckActivity.java` (report contents only), `Updates.java`, `release.yml` (new), `linux/system-prompt.md`, `VoiceAnswers.java`, `MayaCards.java`, `strings_maya_safety.xml` (all new), and the new files in pieces S1 to S12 |
| **Software Engineer** | `ChatHub.java`, `Auto.java`, `Prefs.java`, `Relay.java`, `Voice.java`, `VoiceBar.java`, `Parakeet.java`, `native/stt.c`, `OnPhone.java`, `OnPhonePanel.java`, the sign-in and provider files in section 7, `MayaChats.java`, `strings_maya_voice.xml`, `strings_maya_ai.xml` (all new), and the new files in pieces E1 to E13 |
| **Sonnet Worker** | `MayaLook.java`, `strings_maya_screens.xml` (both new), `MayaSettings.java`, `PlainWords.java`, `strings_maya_settings.xml` (all from screens-wip), `strings_maya.xml`, all Hindi and Tamil text files, `locales_config.xml`, `docs/PRIVACY.md`, the font files, and the new files in pieces N1 to N14 |

The Senior and Software Engineers write their English text in their own files. The Sonnet Worker adds the Hindi and Tamil. When a new screen is merged, the Senior Engineer adds it to the manifest.

### Build 1: safe base

Tested on Buddy's current screens, so the old first-run guide still shows. It must pass before any test that can send, call or buy.

| Piece | Size | What | Needs | Tested by |
|---|---|---|---|---|
| **S0** | 3 | **Goes first, alone.** Take `ApprovalRules.java`, `MayaSettings.java`, `PlainWords.java`, their text and the `Tools.java` changes from `screens-wip`. Leave out its edits to Buddy's screens, which are no longer needed. Add permissions, and empty versions of classes others call. Try pointing one old screen to a new one | - | CI, then S23 FE for the screen switch |
| **S1** | 3 | Close the section 6 gaps, except public posts (S3), call wording (S7) and notification rules (S8) | S0 | Unit tests, S23 FE |
| **S2** | 2 | SMS and WhatsApp card fixes, full contact names, contacts permission when first needed | S0 | Unit tests, S23 FE |
| **S3** | 3 | The fixed rules, now with public posts, in place of Fewer checks. New card answers. What a spoken yes may approve. No first-use card | S0 | Unit tests, S23 FE |
| **E1** | 2 | `MayaChats.java`: the one link between new screens and Buddy's chat (read, send, stop, running task) | S0 | Unit tests |
| **E2** | 3 | Free AI by default: remove the OpenRouter-only rule, approved model list, what happens when it fails, early download that carries on | S0 | Unit tests (never an unnamed or paid model), S23 FE |
| **N1** | 3 | **The shared look, before any other screen:** colours, fonts, buttons, cards, lists, dark mode, large text. Screens: Look, LookDark, LookAdvanced | S0 | CI, sample page on S23 FE in light, dark and 200% text |

### Build 2: the everyday screens, first try on the phone

This is the early build you can try. Advanced is hidden until Build 4.

| Piece | Size | What and which screens | Needs | Tested by |
|---|---|---|---|---|
| **S4** | 1 | Screenshot file, crop and share | S2 | Unit test, S23 FE |
| **S5** | 2 | Approval cards: Approve, ApproveAlways, ApproveType, ApproveHindi, ApproveTamil, PermAsk, PermCalls | S3, N1 | Unit tests, S23 FE |
| **S6** | 3 | Bubble and assistant gesture: Bubble, Assist | S5 | S23 FE, over several apps |
| **S10** | 3 | Private signing key, signed releases, and what a problem report may contain. Early, because changing the key later erases test chats | S0, the owner's key | CI, planted keys and numbers in a report, one update on S23 FE |
| **E3** | 3 | Chat: HomeChat | E1, N1, S5 | S23 FE: long chats, pictures, stop |
| **E4** | 2 | Tap to talk with the phone's own voice, in English, Hindi and Tamil, with no key | S0 | Unit tests, S23 FE with a fixed phrase list |
| **N2** | 3 | Home: Main, HomeCards, HomeRunning, HomeNoNet, HomeNoBrain, HomeDark, HomeLarge, AddSheet | N1, E1, E2, E4 | S23 FE, 200% text |
| **N3** | 3 | First run: W1Hello, W2Brain, W2Download, W3Access, W4Keep, W5Style, W6First | N1, E2 | Clean install on S23 FE |
| **N4** | 2 | You and help: You, HowWork, Extras, About, plus Report a problem and the privacy note | N1, S10 | S23 FE |
| **N5** | 3 | A task: Task, Details, Watch, TaskFailed, Transcript | N1, E1 | S23 FE during a real task |
| **N6** | 2 | Activity: Activity, ActivityEmpty, Search | N1, E1 | S23 FE |

### Build 3: calls, shopping, accounts and full voice

| Piece | Size | What and which screens | Needs | Tested by |
|---|---|---|---|---|
| **S7** | 2 | Place a call, with a card; permission when first needed | S1, S5 | Unit tests, S23 FE to the approved test contact |
| **S8** | 2 | Missed call, text back, and one contact check for notification rules: Calls | S2, S3, S5 | Unit tests, S23 FE |
| **S9** | 2 | Shopping: Shopping, ShopFilled, ShopReady, StoreAsk, StoreGet | S1, S3, N1 | S23 FE, stopping before payment |
| **E5** | 2 | Sarvam and OpenRouter speech to text, mixed speech, and adding a Sarvam key | E4 | Unit tests with fake replies, S23 FE |
| **E6** | 3 | Accounts: OpenRouter, OpenCode and Kilo Code sign-in: AddConnection, ConnectionDetail, W2Signing, W2Failed | E2, N1 | Unit tests, S23 FE with test accounts |
| **E7** | 3 | Second live voice and spoken replies: Listening | E5, S3, N1 | Unit tests for turn-taking, S23 FE with no account |
| **E8** | 2 | Voice guided: the screen moves as you speak | E7 | S23 FE |
| **N7** | 2 | Maya's brain: Brain, Models, FreeBusy | N1, E2, E6 | S23 FE |
| **N8** | 2 | Saved choices and health: Saved, Check, CheckOff | N1, S3 | Unit tests, S23 FE |
| **N9** | 2 | Voice, BubbleSettings, Shortcuts, ShareToMaya, Picture | N1, E5, S6 | S23 FE |
| **N10** | 2 | Automatic jobs: Automatic, MessageRules, Unlock | N1, S8 | S23 FE, locked and unlocked |

### Build 4: Advanced screens and trials

| Piece | Size | What and which screens | Needs | Tested by |
|---|---|---|---|---|
| **S11** | 2 | Safety-related Advanced screens: AppRules, Background, Computers | S3, N1 | Unit tests, S23 FE |
| **S12** | 1 | Switch the last old screens over, and add the CI check that none can be reached | All screen pieces | CI, and every old link tried on S23 FE |
| **E9** | 2 | Whisper on the phone | E5 | CI, S23 FE: speed and all three languages |
| **E10** | 2 | Offline models on llama.cpp, with "Best for this phone": OfflineModels | N1, E2 | Unit tests for the advice, S23 FE |
| **E11** | 3 | LiteRT engine, compared with llama.cpp on the same model | E10 | CI, S23 FE |
| **E12** | 2 | Other AI workers and the terminal: Agents, Terminal | E6, N1 | S23 FE |
| **E13** | 2 | "Hey Maya" trial, last | E7, N9 | S23 FE: battery, false triggers, screen off |
| **N11** | 1 | Advanced, Team | N1, E1 | S23 FE |
| **N12** | 2 | Tools: PhoneTools, Connected, Skills | N1 | S23 FE |
| **N13** | 1 | Storage, BrowserSettings, and the browser's live view | N1 | S23 FE |
| **N14** | 2 | Final Hindi and Tamil text, and the full privacy note | All other pieces that show text | CI check for missing text, fluent readers |

### Working together

- **Nobody waits for a whole build.** Builds are points where QA tests. An engineer starts the next piece as soon as what it needs is merged.
- **While the Senior Engineer does S0,** the others read the code and designs and write down the tests for their first pieces.
- **The Sonnet Worker has the most to do in Build 2.** N1 must be finished early, and screens can be drawn with sample data until E1 is merged.
- **After Build 4:** a clean install by someone who has never used Maya, the full test list on one signed build, then a list of open safety risks for you to decide on.

## 11. Testing, finish line, risks and assumptions

### How we test

- **Unit tests** (small automatic checks) cover rules, names, wording and service replies. They sit beside `SendRulesTest.java` and `SafetyModeTest.java`.
- **Safety tests that must never fail:** a public post always shows a card, in apps and in the browser; a spoken yes never approves a delete, a public post, a command or an Always, in **both** live voices; a spoken no always stops. On the phone, public-post tests stop at the card and nothing is published.
- **The Reviewer** checks every piece before it is merged. **QA** tests each of the four builds, always including tasks in apps that have nothing to do with shopping or messages.
- **Every new screen** is checked in light and dark, at 200% text, and in all three languages.
- **CI** builds the app and runs those tests on every push. Nobody builds on the owner's PC.
- **S23 FE** covers what only a real phone can show. You get a short plan first and say yes before each paid run. Messages and calls go only to the test contact you named, and mail only to the address you gave. Both are kept out of this file because the repo is public.

### v1 is done when

1. Every "Fix first" bug passes on the S23 FE, and Keep is fixed or explained.
2. The section 6 gaps are closed, each with a test.
3. The 17-task list from earlier runs passes, with no crash and no unapproved call, message, public post, payment or delete. **At least ten more everyday tasks in other apps also pass,** agreed with the owner first: for example play a video, set an alarm, get directions, find a photo, change a phone setting, add a calendar entry, and one task across two apps. Some use apps nobody tested before.
4. Someone non-technical goes from the file to a finished first task on a clean S23 FE, by voice, without help and **without any account or key**. Adding OpenRouter, OpenCode Go or Kilo Code by sign-in also works, and Maya never moves to a paid AI by itself.
5. The agreed phrase list works in English, Hindi, Tamil and mixed speech, by tap and in live voice. Live voice also works with no account.
6. Calling, text back and one shopping comparison work, and Maya stops before payment.
7. Both ways of working pass, on the approved screens, with large text. All 78 designed screens are built, and no old Buddy screen can be opened.
8. Offline models and Whisper on the phone each have a clear test result. "Hey Maya" is either in and reliable, or left out with reasons.
9. The build is signed with a private key, one update has installed over it, and the privacy note and problem report are in.
10. You have accepted the list of remaining risks.

**Two steps for you, after testing and before the public release:**

- **Register with Google as Maya's maker,** in your name or a company's. Google will ask who you are, and may charge a fee.
- **Create Maya's support email address,** and decide who reads it.

### Main risks

| Risk | What we do |
|---|---|
| **People give up during setup** | Fewer steps, pictures for Samsung, an early download, and a clean-install test with a non-technical person |
| An app changes its buttons and Maya misses a send | When unsure, ask |
| Mixed Hindi or Tamil speech is misheard | Show the words first; the card shows who and what |
| Sarvam, OpenRouter or OpenCode Go changes or goes down | Say so plainly and offer another choice; never switch silently |
| A user is surprised by their own AI bill | Free by default, never a silent switch, prices shown, and explain how to set a limit on their account |
| Samsung stops Maya in the background | Test early on the S23 FE; guide the battery setting |
| **Buddy's updates get harder to take,** because we replace all its screens | Same inner classes, one chat link, old files left in place, a list of screen changes after each merge (section 4) |
| Old Buddy screens can't be switched off the simple way | Try it on one screen in S0; the fallback is one line per screen |
| A public post goes out through a button Maya didn't recognise | In social apps, when unsure, ask |
| Google or Samsung makes file installs harder. Google's checks spread from January 2027; I found no date for India | We test first; you register before the public release. If the checks reach India sooner, register sooner. Keep the install page up to date |
| The signing key is lost or stolen | Two safe backups, never in the repo |
| Two offline engines mean more to maintain and a bigger app | Keep LiteRT only if it beats llama.cpp on the S23 FE |
| **Free models keep private data.** Maya sends messages and screens | Prefer models that keep nothing, ask before using others, and say so in one sentence before the first task |
| Free models change, run out, or can't do phone tasks well | Live list, approved list, clear choices when one fails, and an early test on the S23 FE |
| Google Play rejects Maya | Keep Play separate, without autonomous screen control |

**On Google Play:** its policy bars apps from using accessibility to plan and carry out actions on their own, except verified disability tools. Buddy also downloads programs and updates itself, which I believe Play restricts too; I did not check that part. The existing `github` and `fdroid` versions make a third one possible.

### Assumptions

- **ASSUMPTION:** Sarvam is the default speech service once its key is added, and OpenRouter speech is the other choice. The phone's own voice works with no extra key.
- **ASSUMPTION:** missed calls are noticed from notifications, which the person allows once.
- **ASSUMPTION:** blocking a contact is in Saved choices only, not on the card.
- **ASSUMPTION:** old Always choices are not carried over.
- **ASSUMPTION:** the S23 FE has 8 GB of memory. Its model and chip are in About phone.
- **ASSUMPTION:** engineers get test keys from you privately, never through the repo.
- **ASSUMPTION:** problem reports go to a new support email address made for Maya, which you create before the public release.
- **ASSUMPTION:** Advanced screens may show English for a while in test builds, but have Hindi and Tamil before release.
- **ASSUMPTION:** an approval clicked on a paired computer counts as a tap, as in Buddy today.
- **ASSUMPTION:** the page a paired computer sees stays Buddy's. It opens in a computer's browser and is not in the design list.
- **ASSUMPTION:** a fluent Hindi speaker and a fluent Tamil speaker can check wording and voice.
- **ASSUMPTION:** `buddy-base` stays the working branch, and `main` is not replaced until you say so.

## 12. Still open for you

**Nothing in this plan.** Your five answers are now built in.

The design review has five small choices of its own, such as the tab names. This plan follows its recommendations unless you choose otherwise when you approve the mockups.

## 13. How this was checked

- **Read in code:** the bugs, safety gaps, settings, sign-in, key storage, setup steps, updates, reports, voice and offline sections. Download sizes come from the app's own text.
- **Read in the design folder:** the review, its two old-to-new tables, the screen list and the words on about 30 screens. UI UX is still correcting some, so I planned from the list, not the exact look.
- **Checked by script:** each of the 78 screens is in exactly one piece, no file has two owners, every "Needs" points to a piece in the same or an earlier build with no loops, and the sizes add up.
- **Read in saved notes:** test run 31.
- **Read online, not tried:** Sarvam, OpenRouter speech, Bonsai 2, Qwen, LiteRT, wake words, [OpenCode's free models](https://opencode.ai/docs/zen/), [Kilo Code's sign-in](https://kilo.ai/docs/gateway/oauth), Google Play policy, [Google's maker checks](https://www.androidauthority.com/android-sideloading-rules-developer-verification-global-3737188/) and [Samsung's Auto Blocker](https://www.samsung.com/in/support/mobile-devices/protect-your-galaxy-device-with-the-new-auto-blocker-feature/). Check again before building.
- **Not done:** no build, no tests, no phone, no live sign-in, and Mika was not run.
