# Development Status

## 2026-11-30 update
- **Real AI connected (free tier): Groq** — `openai/gpt-oss-120b` for analysis, `whisper-large-v3` for transcription (`LLM_PROVIDER=groq`, `STT_PROVIDER=groq`, `GROQ_API_KEY`).
- **End-to-end on real audio:** a synthesised 40 s phone-quality m4a went through transcribe → summary → facts → memory → next steps → follow-up draft. Whisper transcript near-perfect ("demo" heard as "memo").
- **Eval (3 synthetic conversations, small sample):** commitments precision 1.0 / recall 1.0, owner agreement 0.8, intent 3/3, unsupported-fact rate 0.10, no hallucinated terms, no segment refs in summaries.
- **Bugs found by real runs and fixed:** schema cleaner deleted fields named `title` (broke next-steps for every provider); customer/salesperson names mixed up (prompt now names both); invented weekdays in titles; "right away"/"the next day" not resolved.
- **App simplified:** 3 tabs (Today · Calls · Customers); Settings behind a gear; Calls merged with recordings; call screen is one scroll; onboarding 4 steps; Insights, Calendar and Actions screens removed (data kept).
- **Real S23 file names confirmed** (`Call <number|name>_yyMMdd_HHmmss.m4a`, older `Call recording …`); import, duration, playback and contact suggestion verified on the device by the user.

_Last updated: 2026-11-29 · Build environment: Linux container, no emulator/KVM, no AI provider keys._

Legend: ✅ done & verified here · 🟡 implemented, needs verification elsewhere · ⛔ blocked · ⏳ not started

## Verification summary

| What | Result | How |
|---|---|---|
| Android `assemblePlayDebug` / `assembleSideloadDebug` | ✅ both APKs build | Gradle 8.11.1, AGP 8.7.3, Kotlin 2.0.21, SDK 35 |
| Flavour permission split | ✅ | `aapt2 dump permissions`: `READ_CALL_LOG` only in sideload APK |
| Android pure-JVM unit tests (34) | ✅ 34/34 pass | parser, matcher, phone numbers, reminder/DST logic, insights, **API contract** |
| Android Robolectric tests (39: Room DAOs, recording ingestion repo, reminders/actions repo, ViewModel, permission gating, sync via MockWebServer, Compose UI) | ⛔ compile, not run | Robolectric downloads `android-all-instrumented-14-robolectric-10818077-i7.jar` from Maven Central at test time; this environment's network returns 404/429 for that file (small artifacts download fine). Run `./gradlew testPlayDebugUnitTest` on a dev machine/CI. |
| Backend tests (80) | ✅ 80 pass on SQLite **and** on PostgreSQL 16 | `pytest`; `TEST_DATABASE_URL=postgresql+psycopg://…` |
| Alembic migration | ✅ upgrade → downgrade → upgrade on PostgreSQL 16 | incl. partial unique indexes |
| Live stack smoke test | ✅ | uvicorn + Redis + Celery worker + PostgreSQL: register → consent → customer → call → upload real AAC/m4a (encrypted at rest) → duplicate rejected (409 + id) → process → worker runs pipeline; audio validated; transcription failed **honestly** (`not_scripted`, no STT key) |
| Audio format detection on real encoder output | ✅ m4a, mp3, wav, aac (ADTS), ogg/opus | ffmpeg-generated files; AMR verified with synthetic frames (no AMR encoder available) |
| Real speech-to-text / LLM quality | ⛔ | No `DEEPGRAM_API_KEY` / `ANTHROPIC_API_KEY` in this environment. Harness ready: `python -m evals.run_eval llm` |
| UI rendering / interaction on a device | ⛔ | No emulator (no KVM). Compose UI tests exist (Robolectric) but are blocked as above. |
| Samsung Galaxy S23 real recordings | 🟡 **[DEVICE]** | See device test plan below |

## Phase status

### Phase 0 — Architecture ✅
PRD, ARCHITECTURE, DATABASE_SCHEMA, API_SPECIFICATION, IMPLEMENTATION_ROADMAP, TECHNICAL_RISKS.

### Phase 1 — Android foundation ✅ (UI 🟡 not visually verified)
- Hilt, Room (SQLCipher, Keystore-wrapped key), DataStore prefs, Material 3 design system (light/dark), 5-tab navigation, notification deep links.
- Onboarding (10 steps; optional steps skippable; consent gate for recording laws).
- Settings, Privacy (cloud toggle off by default, retention, export JSON, delete all/account), Cloud account (sign in/up, server URL, HTTPS enforced).
- Customers: list/search/filters, profile, timeline with notes, memory with conflicts, edit, delete (cascade + queued server deletion).
- Dashboard: Today's Priorities, counts, AI recommendations, meetings, high-intent customers, recent activity, demo data load/remove.
- Demo data: every row flagged `isDemo`, DEMO badge, never uploaded, removable in one tap.

### Phase 2 — Recording ingestion ✅ logic · 🟡 device
- SAF folder (persisted URI permission, Samsung `Recordings/Call` hint), periodic WorkManager scan + foreground scan + post-call scans, lookback window, full rescan.
- Manual import (`ACTION_OPEN_DOCUMENT`, persistable grant, copy fallback), Share-to-app (`SEND`/`SEND_MULTIPLE`, copied to private storage).
- Metadata (MediaMetadataRetriever), SHA-256 dedupe (URI + checksum), unsupported/corrupt handling, 200 MB cap.
- Samsung filename parser; scoring matcher with "never silently mis-attach" rules; manual matching UI (calls nearby, customers by name/number, create from contact, new customer); unlink.
- Media3 playback, synced transcript highlighting, tap-to-seek from evidence chips.
- Delete removes only app-held copies — never the user's original file.

### Phase 3 — Backend foundation ✅
FastAPI, JWT + rotating refresh tokens with reuse detection, Argon2id, per-user scoping on every query, rate limiting, error envelope, redacting JSON logs, encrypted storage (Fernet local / S3 SSE), upload validation (magic bytes, checksum, size), Celery with acks-late and backoff retries, OpenAPI at `/docs`. Android Retrofit client with token refresh, streaming upload, workers for upload/poll/sync.

### Phase 4 — AI intelligence ✅ (quality ⛔ untested with real models)
STT abstraction (Deepgram diarised / Whisper), editable transcripts that keep segment IDs, LLM abstraction (Claude / GPT / scripted-for-tests), strict JSON schemas + Pydantic validation, grounding checks (facts citing missing segments dropped; numbers/names not in cited text flagged "verify"), sentiment ≠ intent, call detail tabs.

### Phase 5 — Customer memory ✅
Deterministic merge with value keys, reinforcement, conflict detection (both facts flagged + linked), user resolution endpoint, profile fields filled only when empty, history context for recommendations.

### Phase 6 — Next Best Action ✅
LLM proposals → rule-based priority, deterministic date resolution (never invents a time; ambiguous phrases flagged), dedupe against open actions (server + same key algorithm on device), evidence required for "commitments", suggestion cap, feedback-informed down-ranking (documented; no model training), approval workflow on device.

### Phase 7 — Reminders ✅ logic · 🟡 device
AlarmManager exact/inexact fallback, notification actions (Done / Snooze 1h), boot/package-replaced/time/zone re-arming, missed-while-off reminders fire shortly after boot, one active reminder per action, device calendar sync (CalendarContract) with update/delete, server reminder API with duplicate/past/DST handling.

### Phase 8 — Testing & release 🟡
Tests written for every layer (see table). Remaining: device matrix, battery measurement, AI evaluation with real keys, security review, signed release build.

## Blocked items and how to unblock

| Item | Unblock |
|---|---|
| Robolectric tests | Run on a machine with normal Maven Central access (or pre-seed `~/.m2/repository/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/`). |
| Real STT + LLM evaluation | Provide `DEEPGRAM_API_KEY` and `ANTHROPIC_API_KEY` (server-side), then `python -m evals.run_eval llm` and review `evals/out/`. |
| Device verification | Steps below on a Galaxy S23. |

## [DEVICE] Galaxy S23 test plan

1. Phone › Settings › Record calls › Auto record → make 3 calls (saved contact, unsaved number, very short call).
2. ✅ Folder and file-name pattern confirmed from the user's S23 (`Recordings/Call/Call 9518298220_261029_064847.m4a`); parser handles it (tests added).
3. Onboarding: pick `Recordings/Call`; confirm recordings appear within one scan; reboot; confirm the folder grant survives.
4. My Files › long-press a recording › Share › Sales Assistant → imported, playable, duplicate on second share.
5. Grant Caller ID role; receive a call from a saved customer and from an unknown number; note whether the caller card appears for **contacts** (Android may not route contact calls to non-dialer screening apps) and for **outgoing** calls.
6. Approve an action with a time 2 min ahead; lock the phone; confirm the notification; test Done/Snooze. Repeat with exact alarms denied.
7. Change time zone; confirm the reminder keeps its wall-clock time.
8. Samsung battery: check whether "Put unused apps to sleep" delays the periodic scan.
9. Sideload build: grant call log; confirm calls/durations import and recordings auto-match.

## Known limitations

- Samsung filename pattern is based on observed One UI behaviour, not a documented API; unknown patterns fall back to manual matching.
- No call direction in recording file names → recording-derived calls are "Call" (unknown direction) unless matched to a call-log/screening entry.
- Call screening may not deliver calls from saved contacts or outgoing calls (platform behaviour; device-dependent).
- Whisper provider can't separate speakers and rejects files > 25 MB.
- Date resolver is English-only (the LLM supplies an English paraphrase of spoken phrases); the 19-case date set was written together with the resolver, so its 100% score is a regression guard, not a generalisation measure.
- Rate limiting is in-process; use a shared store if running several API replicas.
- Google Calendar integration is via the on-device calendar provider (no server OAuth); events appear once the device syncs.
- Feedback only re-ranks suggestion types; there is no learning beyond that.
- Release signing, crash reporting and analytics are not configured.
- Debug APK is ~90 MB (all-ABI SQLCipher natives + full icon set); add `abiFilters "arm64-v8a"` and R8 for the beta.

## Build-environment notes

- Gradle wrapper pinned to 8.11.1 (Kotlin 2.0.21's Gradle plugin fails on Gradle 8.14 with a `friendPathsSet` error).
- `settings.gradle.kts` lists `mavenLocal()` first: this container's access to Maven Central was intermittently throttled, so some artifacts were pre-fetched into `~/.m2`. It is harmless elsewhere (Gradle falls through to Google/Maven Central).
- Backend pins `redis==6.4.0`/`kombu==5.7.0` (the earlier `redis==5.2.1` pin was incompatible with kombu's Redis transport — found during the live Celery smoke test).
