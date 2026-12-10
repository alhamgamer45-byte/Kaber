# Architecture (2.0)

AI request -> `ToolValidator` (allowlist, typed args) -> `ActionPipeline` (permission -> resolve -> confirm -> execute) -> real `Outcome` returned to the model.

- `core/` pure Kotlin: Tools, Pipeline, Contacts (matching), OfflineIntents, Conversation, Research, Markdown, Connection. Gateways are interfaces; tests use fakes.
- `app/engine/KabirEngine`: app-level singleton (`KabirApp`) shared by `MainActivity` and `PanelActivity`; owns state, history, orb state, connection checks.
- `app/overlay/`: `FloatingService` (foreground, type specialUse) draws only a native `MiniOrbView` through WindowManager. Tap -> `PanelActivity` (translucent Compose activity, visible, so mic/keyboard/startActivity are allowed). An AppOps watcher stops the service if overlay permission is revoked. State in SharedPreferences "floating".
- Contacts: IO-thread lookup; `ACTION_PICK` on Phone.CONTENT_URI as no-permission fallback; contact list never leaves the phone.
- Prompt injection: after web content is read in a turn, side-effect actions require confirmation.
- Backend: Anthropic-format messages on the wire; Gemini translated server-side. Bearer token, rate limit, size limit, privacy-safe logs.

## 3.0 additions
- `core/Missions.kt`: `MissionRunner` runs validated actions step by step through `ActionPipeline`; state is a StateFlow the UI renders. Rewritten in part 2: missions run in a background scope, state is saved after every change through `Persist`, `continueMission` retries only unfinished steps. `AgentTools.kt` is the single control point for missions, memory and routines (AI tools, voice and UI). `create_mission` steps are validated by `ToolValidator`; agent tools cannot nest inside a plan.
- `core/Routines.kt`: routines are stored as tool JSON and decoded through `ToolValidator`, so tampered storage cannot inject an action.
- `core/MemoryBook.kt`: approval, replacement, deletion, secret refusal. `MemoryRepository` persists it with the Keystore `SecureStore` and migrates the old format.
- `core/NotificationIntel.kt` + `notifications/NotificationAccess.kt`: opt-in per app, in-memory only, filtered on the phone and again on the server.
- `backend/src/ai/providers.ts`: provider order, model allowlist, fallback with `fallbackFrom` in the reply and `/api/status`.
- `backend/src/services/features.ts`: analyze, briefing, study, notification summary. File and notification content is treated as untrusted data and never logged.

## Data model (3.0 part 2)
Encrypted JSON via `SecureStore` (no SQL; small data, and the core stays testable without Android).
- `missions`: Mission{id,name,request,state,steps[id,title,action,state,needsConfirmation,startedAt,finishedAt,result,error,verified],events[at,text],routineId,createdAt,updatedAt}
- `memory2`: MemoryItem{id,category,title,content,approved,createdAt,updatedAt}
- `routines2`: {routines[id,name,phrases,steps,icon,enabled,schedule{days,hour,minute},shortcut,builtIn], runs[routineId,trigger,missionId,result,at]}
Scheduling: `RoutineScheduler` (WorkManager one-time work, re-queued after each fire) posts a notification; `MainActivity` handles `EXTRA_ROUTINE`.
