# Jarvis (`AgyDroid`)

> **Native Android voice & autonomous agent assistant with on-device ONNX wake-word detection, hybrid offline/cloud LLM routing, Markdown skills, and Android Accessibility automation.**

[![Platform: Android](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026%E2%80%9335)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Language: Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20M3-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Inference: ONNX + MediaPipe](https://img.shields.io/badge/On--Device%20AI-ONNX%20Runtime%20%2B%20MediaPipe-005CED)](https://onnxruntime.ai/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

---

## Architecture Overview

```text
  [16 kHz Mono PCM Audio (80 ms chunks)]
                  │
                  ▼
  ┌───────────────────────────────────────────────────────────┐
  │ 3-Stage openWakeWord ONNX Pipeline (WakeWordDetector.kt)  │
  │ melspectrogram.onnx ─► embedding_model.onnx ─► hey_jarvis │
  └───────────────────────────────────────────────────────────┘
                  │  "Hey Jarvis" detected (lock-screen aware)
                  ▼
  ┌───────────────────────────────────────────────────────────┐
  │ AgentOrchestrator.kt (Hybrid Brain Router + PrivacyGuard) │
  │  • Tier 1: LocalCommandEngine + MarkdownSkillStore (0 ms) │
  │  • Tier 2: OnDeviceLlmEngine (MediaPipe Tasks GenAI)      │
  │  • Tier 3: LlmAgentClient / WebAnswerEngine (Cloud + Web) │
  └───────────────────────────────────────────────────────────┘
                  │  Tool Calls & Step Traces
                  ▼
  ┌───────────────────────────────────────────────────────────┐
  │ Execution & Safety Layer                                  │
  │  • AgyAccessibilityService (UI inspection & actions)      │
  │  • AppIntentExecutor (Intents, Calls, Alarms, Termux)     │
  │  • FloatingOverlayService (Live step HUD + Emergency Stop)│
  └───────────────────────────────────────────────────────────┘
```

---

## Core Features

- **On-Device Wake-Word Detection (`ONNX Runtime Android`):** Runs a real-time 3-stage `openWakeWord` pipeline (`melspectrogram.onnx` → `embedding_model.onnx` → `hey_jarvis_v0.1.onnx`) in a foreground microphone service (`JarvisWakeWordService`), complete with live RMS/dB/score telemetry, boot auto-start (`BootReceiver`), and a Quick Settings tile (`JarvisTileService`).
- **Hybrid Multi-Tier Brain Routing:**
  - **Tier 1 (Instant Offline):** `LocalCommandEngine` handles direct actions, Termux commands (`RUN_COMMAND`), app launches, timers, and user-authored `.md` skill workflows with zero API latency.
  - **Tier 2 (On-Device LLM):** Local inference via `MediaPipe Tasks GenAI` (`OnDeviceLlmEngine`).
  - **Tier 3 (Cloud & Web):** External LLM API routing (`LlmAgentClient`) and web synthesis (`WebAnswerEngine`) protected by `PrivacyGuard` and encrypted credentials (`SecureConfigStore` via `androidx.security.crypto`).
- **Autonomous UI Automation with Kill Switch:** `AgyAccessibilityService` and `AppIntentExecutor` execute multi-step device tasks while `FloatingOverlayService` renders live step progress and an always-accessible **Emergency Stop** pill.
- **Composable Markdown Skills:** Create and trigger reusable multi-step routines (e.g., `study_mode.md`, `brave_search.md`) managed through `SkillsScreen` and `MarkdownSkillStore`.
- **Ecosystem IPC:** Designed to pair with companion local Android apps such as [`KathfordNotifier`](https://github.com/Anshgrinds/KathfordNotifier) for voice-queried academic alerts and PDF summaries.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| **Language & UI** | Kotlin, Jetpack Compose, Material 3, Navigation Compose |
| **Wake-Word Pipeline** | ONNX Runtime Android (`melspectrogram.onnx`, `embedding_model.onnx`, `hey_jarvis_v0.1.onnx`) |
| **LLM & Networking** | MediaPipe Tasks GenAI, OkHttp, Kotlin Coroutines |
| **Security & Storage** | AndroidX Security Crypto (`EncryptedSharedPreferences`), local Markdown skill store |
| **Android APIs** | AccessibilityService, Foreground Services, System Overlay, Quick Settings Tile, TTS |
| **SDK Targets** | `minSdk 26` (Android 8.0) • `compileSdk / targetSdk 35` • Java 17 |

---

## Project Structure

```text
app/src/main/
├── assets/
│   ├── melspectrogram.onnx        # Stage 1 audio feature extractor
│   ├── embedding_model.onnx       # Stage 2 speech embedding model
│   └── hey_jarvis_v0.1.onnx       # Stage 3 wake-word classifier
└── java/com/agydroid/app/
    ├── agent/                     # AgentOrchestrator, LocalCommandEngine, OnDeviceLlmEngine,
    │                              # LlmAgentClient, WebAnswerEngine, PrivacyGuard
    ├── automation/                # AgyAccessibilityService, AppIntentExecutor, FloatingOverlayService
    ├── data/                      # AgentModels, MarkdownSkillStore, SecureConfigStore
    ├── ui/screens/                # AgentScreen, JarvisAssistActivity, SkillsScreen, SettingsHealthScreen
    └── wakeword/                  # WakeWordDetector, JarvisWakeWordService, JarvisTileService, BootReceiver
```

---

## Getting Started

### Prerequisites
- Android Studio (Ladybug or newer) with JDK 17
- Android SDK 35
- Physical Android device (API 26+) recommended for microphone wake-word and Accessibility testing

### Build & Install

```bash
git clone https://github.com/Anshgrinds/jarvis.git
cd jarvis
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### First-Run Permissions
Open **Settings & Health** inside the app to enable optional capabilities as needed:
1. **Microphone & Notifications** — required for continuous `"Hey Jarvis"` wake-word listening.
2. **Display Over Other Apps** — enables the live automation progress pill & Emergency Stop control.
3. **Accessibility Service** — required only for multi-step cross-app UI automation.
4. **API Keys / On-Device Model** — configured locally inside `SecureConfigStore` (never hardcoded in source).

---

## License

Licensed under the [MIT License](LICENSE).
