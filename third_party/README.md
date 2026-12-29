# Third-party components

Formulas in the chat are drawn by **JLaTeXMath** (the Android port), which is kept here as Java source and built
into the app with it; its fonts and tables ship inside the APK as assets. Maya's built-in Linux runs through
**proot**, which ships inside the APK as native libraries
(named `lib*.so` so Android extracts them). They are built from source by [`native/build.sh`](../native/build.sh)
with the Android NDK in CI (or Termux's clang on a phone), the way Termux builds them. The sources are here:
proot and libandroid-shmem as git submodules at their release tags, and the three files of talloc that the build
uses (`talloc.c`, `talloc.h`, `lib/replace/replace.h`), unchanged from the talloc 2.5.0 release.

| File in the APK | Component | Version | Licence | Source |
|---|---|---|---|---|
| `libproot.so`, `libproot-loader.so` | PRoot (Termux fork) | 5.1.107.102 | GPL-2.0 ([text](proot-LICENSE.txt)) | [`proot/`](proot), https://github.com/termux/proot (tag v5.1.107.102) |
| `libtalloc.so` | talloc | 2.5.0 | LGPL-3.0-or-later ([text](talloc-LICENSE.txt)) | [`talloc/`](talloc), from https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz |
| `libandroid-shmem.so` | libandroid-shmem | 0.7 | BSD-3-Clause ([text](libandroid-shmem-LICENSE.txt)) | [`libandroid-shmem/`](libandroid-shmem), https://github.com/termux/libandroid-shmem (tag v0.7) |
| `libmayastt.so` | Maya's own on-phone speech to text ([`native/stt.c`](../native/stt.c)), built with sherpa-onnx's C API header | 2.0.1 | Apache-2.0 ([text](sherpa-onnx-LICENSE.txt)) | [`sherpa-onnx/c-api.h`](sherpa-onnx), unchanged from https://github.com/k2-fsa/sherpa-onnx (tag v2.0.1) |
| `classes.dex`, `assets/third_party/jlatexmath/res` | JLaTeXMath (Scilab), Android port by noties | 0.2.0, changed (see its README) | GPL-2.0-or-later with a linking exception; fonts: Knuth's licence, the dsrom licence and SIL OFL 1.1 ([texts](jlatexmath-LICENSE.txt)) | [`jlatexmath/`](jlatexmath), https://github.com/noties/jlatexmath-android (tag v0.2.0) |
| `assets/grace/model.onnx`, `voice.bin` | KittenTTS 2 nano (int8) and its voice "grace" (voice converted to raw floats) | 2 nano | Apache-2.0 ([text](grace-voice-LICENSE.txt)) | https://huggingface.co/KittenML/kitten-tts-2-nano |
| `assets/grace/gold.tsv`, `silver.tsv`, `cmu.tsv`, `vocab.tsv` | misaki's dictionaries and the CMU Pronouncing Dictionary, converted to sorted text | misaki 0.9.4 | Apache-2.0; CMUdict: BSD-2-Clause ([texts](grace-voice-LICENSE.txt)) | https://github.com/hexgrad/misaki, KittenML's g2p files |
| `assets/grace/bart.bin`, `bart.txt` | graphemes_to_phonemes_en_us (tiny BART), weights converted to raw floats | | Apache-2.0 ([text](grace-voice-LICENSE.txt)) | https://huggingface.co/PeterReid/graphemes_to_phonemes_en_us |
| `libonnxruntime.so`, `libonnxruntime4j_jni.so` | ONNX Runtime, the prebuilt Android library from Maven Central | 1.32.0 | MIT ([text](onnxruntime-LICENSE.txt)) | https://github.com/microsoft/onnxruntime |

Downloaded at runtime, not bundled: Alpine Linux (minirootfs and packages, various open-source licences,
https://alpinelinux.org), Claude Code (Anthropic, installed with Anthropic's official installer under
Anthropic's terms), Codex (OpenAI, from npm), Android build-tools and the Android platform (Google,
Android SDK terms), fetched only when developer mode's toolchain is set up. Only when the user downloads Parakeet
(Settings → Voice): sherpa-onnx 2.0.1's Android libraries (Apache-2.0) with ONNX Runtime (MIT), from k2-fsa/sherpa-onnx's
GitHub release, and NVIDIA's Parakeet TDT 0.6B v3 speech model (CC BY 4.0) in sherpa-onnx's format, from Hugging Face
(csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8).

Fonts: Geist and Geist Mono (SIL Open Font License, `app/src/main/assets/fonts/OFL-Geist.txt`).
Icons: Material Symbols (Apache-2.0).
