# TinyVLM-BD Android app

Read Bangla–English documents, handwriting and prescriptions on your phone. Ask questions about
a page, get the answer with a confidence badge.

<p>
  <img src="../docs/images/screenshot_library.png" width="200">
  <img src="../docs/images/screenshot_chat.png" width="200">
</p>

## Features

- Add documents from **PDF**, **gallery**, **camera** or the **document scanner** (ML Kit)
- **Read page**: full transcription of a page
- Ask questions in Bangla or English; follow-up questions keep the context
- **Prescription mode**: explains a prescription in English or Bangla
- Every answer shows confidence and whether it was **found on the page** (threshold 0.85)
- Copy, share and retry answers; search across all pages of a document
- Light and dark theme, Bangla and English interface

## Where answers come from

| Mode | How it works | Needs |
|---|---|---|
| **Automatic** (default) | Uses the online server when it is reachable, otherwise the phone. Checks again every 45 s and switches without losing the chat. | Model downloaded for offline use |
| **Online only** | Sends the page and question to the Kaggle server ([server/README.md](../server/README.md)) | Internet, server running |
| **On-device only** | Runs the model on the phone with llama.cpp | Model downloaded, ~8 GB RAM |

Change the mode in *Settings → Where answers come from*.

## Install (users)

1. Download the APK from [Releases](../../../releases) and install it.
2. On the first screen tap **Download model** (≈ 5.4 GB from Hugging Face, one time, checked with SHA-256).
   You can continue in online mode while it downloads.

## Build (developers)

**Requirements**

- Android Studio (AGP 9.x), JDK 17+
- SDK Manager → SDK Tools: **NDK 28.2** and **CMake 3.22.1**
- A real **arm64** phone (the native library is built for `arm64-v8a` only; emulators are too slow)

**Steps**

1. Open this `app/` folder in Android Studio and let Gradle sync.
   The first build downloads llama.cpp (pinned commit `1094646c1fb706b0bc7cf3569c707a173032a01d`)
   and compiles it; this takes a few minutes.
2. For online mode, put your server in `engine/ServerConfig.kt` (`URL`, `API_KEY`), or leave
   them empty and type them in the app under *Settings → Server*. Do not commit a real API key.
3. **Run** on the phone, or **Build → Generate App Bundles or APKs → Generate APKs**.

## Project structure

```
app/src/main/
├── cpp/                  llama.cpp + mtmd via JNI (tinyvlm_jni.cpp, CMakeLists.txt)
└── java/com/example/tinyvlmbd/
    ├── engine/           InferenceEngine, LlamaCppEngine (on-device), RemoteEngine (server),
    │                     HybridEngine (automatic switching), EngineManager
    ├── model/            ModelSource (HF links, checksums), ModelDownloader
    ├── data/             Room database, repository, PageReader (background page reading)
    ├── ui/               Compose screens: Setup, Library, Document, ModelSetup; theme, components
    └── MainActivity.kt
```

## Technical details

| | |
|---|---|
| Language / UI | Kotlin 2.2, Jetpack Compose (BOM 2026.02) |
| Min / compile SDK | 26 / 37 |
| Database | Room 2.8 |
| Native engine | llama.cpp + libmtmd, built with `armv8.2-a+dotprod+fp16` |
| Model | Q4_K_M GGUF (4.84 GB) + mmproj f16 (0.60 GB) |
| Image input | resized to 768 × 768 |
| Server API | llama-server `/completion`, streaming (SSE), Bearer token |

## Known limits

- On-device mode needs a phone with about 8 GB RAM; answers are slower than online mode.
- Online mode works only while the Kaggle server notebook is running (up to about 11.5 hours per run).
