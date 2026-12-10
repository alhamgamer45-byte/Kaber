# KABIR 2.0 — personal AI assistant for Android

Native Android app (Kotlin, Compose, Material 3) + a small Node/TypeScript backend.
The backend holds all AI/search keys. **No key is ever inside the APK.**

## Honest status

| Part | State |
|---|---|
| `core` (tools, pipeline, missions, memory, routines, parsing) | Compiled and tested: 48 tests pass |
| Backend (Claude primary, Gemini optional, research, weather, status, allowlisted tools) | Tested: 29 tests pass, `tsc` clean. AI calls only against mocks |
| Android `app` module (UI, floating bubble, voice, device control) | Written, **never compiled or run here** (no Android SDK). Expect to fix a few compile errors on first build |
| Floating microphone on Android 14+ | **Unverified on a real device** |

## What changed in 2.0
- Real connection status (Not configured / No internet / Server unreachable / AI key rejected / Connected) with Retry and Diagnose. Never a fake "Online".
- Contacts: lookup off the main thread, Hindi/Hinglish names, relations (mom, papa...), aliases, duplicate picker, picker fallback when READ_CONTACTS is denied, dialer fallback when CALL_PHONE is denied.
- Floating bubble over other apps (overlay permission, foreground service with a Stop notification, draggable, snaps to edges). Tap opens a panel activity where the mic is legal. The service itself never records.
- Redesigned UI: Inter font, compact AI core with state animations, markdown, code blocks, links, source cards, copy, retry, read-aloud and stop.
- Opening animation (~3.9 s): system splash, then a Compose Canvas sequence (core, rings, particles, mascot reveal, orbit, waveform, wordmark) built from your logo. Tap or Back skips it. Plays once per launch, never delays startup, needs no internet. Skipped if system animations are off.
- Tools: `prepare_call`, `prepare_whatsapp`, `start_research` and the rest of the allowlist. Messages are only ever prefilled, never auto-sent.

## KABIR 3.0: Agent Missions, Memory 2.0, Smart Routines

**Tested here (automated logic):** pure-Kotlin `core` (48 tests) and backend (29 tests).
**Needs a real phone:** every screen, Android API call, notification, WorkManager, shortcut and voice. The `app` module has **never been compiled**; no APK exists yet (no Android SDK in my workspace). Build with GitHub Actions (`.github/workflows/build.yml`) or Android Studio and expect a few compile errors to fix.

| Module | Core logic tested here | Android side (unverified) |
|---|---|---|
| Missions: CREATED, PLANNING, AWAITING_APPROVAL, RUNNING, AWAITING_USER_INPUT, COMPLETED/FAILED/CANCELLED (+PAUSED); per-step id, validated args, timestamps, result, error, confirmation flag; pause, resume, cancel, retry; saved and reloaded; interrupted missions show as cancelled | Yes | Missions screen, home card |
| Memory 2.0: 8 categories, explicit save with confirmation, relevant-only retrieval, edit, delete, search, filter, export, clear all, disable, secret/OTP/card refusal | Yes | Memory screen, export share sheet |
| Smart Routines: builder (name, icon, add, reorder, parameters, remove), manual, voice, schedule, shortcut, pause, delete, run history; Morning/Night/Study defaults | Yes, incl. next-fire-time maths | Builder UI, WorkManager notification, shortcuts |
| 17 AI tools (mission, memory, routine control) | Validation, permissions, confirmation: yes | Needs live Claude/Gemini to see the model choose them |

Scheduled routines **notify you at the set time; tapping the notification runs the routine in the foreground.** Deliberate: Android blocks silent background launching/settings changes, and no silent monitoring is allowed. WorkManager is inexact (may be minutes late). No always-on service, no exact alarms.

Rules enforced in code: allowlisted tools only; calls, messages, reminders, memory save/edit/delete and routine create/edit/delete ask first; WhatsApp/SMS only prefilled, never sent; `create_mission` reports "started", never "completed"; a step is DONE only if the phone reported success (brightness also reads back within 8). Torch, volume and app launches cannot be read back.

Storage: local, encrypted (Keystore AES-GCM) JSON: missions (last 30), memory, routines + run history. No new backend storage, no cloud sync. Keys stay on the server.

Earlier 3.0 features (notification intelligence, Share-to-analyze, briefing, study, fallback) are unchanged; see docs/ARCHITECTURE.md.

**Not built:** research PDF export, on-device AI model, wake word, cloud memory sync, listing tomorrow's reminders in the Night routine. Nothing was run against the real Claude or Gemini APIs here (no network), so live answer quality is unverified.

Verification rule for missions: a step is "done" only if the phone reported success and, where Android allows reading it back (brightness), the value matches. Torch, volume and app launches can't be read back, so they show as reported by the phone, not verified.

New backend settings: `ANTHROPIC_MODELS`, `GEMINI_MODELS` (allowlists), both API keys for fallback. New endpoints: `/api/analyze`, `/api/briefing`, `/api/study`, `/api/notifications/summarize`, `/api/providers`.

## Limits you should know
- Force-stopping the app, or aggressive battery managers (OEM), remove the bubble. It comes back when you open the app. No boot restore.
- No wake word. No background listening.
- Reminders are inexact alarms.
- Gemini grounding for research may not be on the free tier; set `SEARCH_API_KEY` (Tavily or Brave) for reliable research.
- Dark theme only.

## Backend setup
```
cd backend
cp .env.example .env     # fill in values
npm test
npm start                # node >= 22.6
```
`.env`: `ANTHROPIC_API_KEY`, `ANTHROPIC_MODEL`, `SEARCH_API_KEY`, `BACKEND_PORT` (default 8787), `APP_TOKEN` (long random string; same value goes into the app). Optional `GEMINI_API_KEY`.
Check: `GET /api/health`, `GET /api/status?fresh=1` (with `Authorization: Bearer <APP_TOKEN>`).

## Backend URL to enter in the app (Settings → Connection)
- Android emulator, backend on your computer: `http://10.0.2.2:8787`
- Physical phone, backend on the same phone (Termux): `http://127.0.0.1:8787`
- Physical phone, backend elsewhere: a hosted `https://...` URL (plain http is blocked except for the three local hosts above)

## Build the APK
No SDK here, so build with either:
1. Android Studio: open `android/`, Run `assembleDebug`.
2. GitHub Actions: push the repo; `.github/workflows/build.yml` runs backend tests, core tests, builds and uploads `kabir-debug-apk`.

Uninstall any older KABIR first: debug keystores differ, so Android refuses to update over it.

## Docs
`docs/ARCHITECTURE.md`, `docs/TEST_CHECKLIST.md` (17 manual tests).
