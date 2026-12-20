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
| LM-1 | in progress | 2026-12-20 | RAM tiers: `modelFit` + `ModelFitTest` (testGithubDebugUnitTest); list UI not built |
| LM-2 | todo | | |
| LM-3 | todo | | |
| LM-4 | todo | | |
| LM-5 | todo | | |
| LM-6 | todo | | |
| VO-1 | todo | | |
| VO-2 | todo | | |
| VO-3 | todo | | |
| VO-4 | todo | | |
| VO-5 | todo | | |
