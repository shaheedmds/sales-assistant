# Architecture

```
┌────────────────────────── Android (Kotlin / Compose) ──────────────────────────┐
│ feature/*  (Compose screens + ViewModels, MVVM, StateFlow UI state)            │
│     │                                                                          │
│ domain/    (models, repository interfaces, use cases — pure Kotlin)            │
│     │                                                                          │
│ data/      local (Room + SQLCipher, DataStore)  remote (Retrofit/OkHttp)       │
│            repository implementations, recording ingestion, matcher            │
│     │                                                                          │
│ core/      design system, permissions, security (Keystore), notifications      │
│ workers/   RecordingScanWorker, UploadWorker, AnalysisSyncWorker, alarms       │
│ services/  CallScreeningService (caller card), ShareReceiverActivity           │
└───────────────────────────────▲────────────────────────────────────────────────┘
                                │ HTTPS + JWT (access 15 min / refresh 30 d, rotated)
┌───────────────────────────────┴──── Backend (FastAPI) ─────────────────────────┐
│ api/v1 routers → services → repositories → SQLAlchemy models (PostgreSQL)      │
│ storage/ (S3-compatible or encrypted local FS)    security/ (JWT, Argon2)      │
│ workers/ Celery (Redis broker) → pipeline.runner (idempotent stage machine)     │
│ ai/  providers/llm (Anthropic, OpenAI)  providers/stt (Deepgram, OpenAI)       │
│      services: summarizer, extractor, grounding, memory, nba, dates, drafts    │
└────────────────────────────────────────────────────────────────────────────────┘
```

## Key decisions

| Decision | Choice | Why |
|---|---|---|
| Android module layout | Single Gradle `:app` module with strict package layering (`core/data/domain/feature`) | Fast builds for a one-person team; packages map 1:1 to future Gradle modules. |
| Local-first | Room is the source of truth on device; the backend is the processing + backup tier | App remains useful offline and without cloud consent. |
| IDs | Client-generated UUIDv4 strings on both sides | Idempotent upserts from the device, no ID remapping. |
| DB encryption | SQLCipher with a random 32-byte passphrase wrapped by an Android Keystore AES-GCM key | Recordings metadata + transcripts are confidential. |
| Recording storage on device | **Not copied** by default — we keep the SAF/document URI and read on demand | Avoids doubling storage; delete-from-app never deletes the user's original unless they choose. Share-imported files (temporary grants) **are** copied into app-private storage because the grant expires. |
| Live caller ID | `CallScreeningService` (role, API 29+) → notification | Policy-safe; no dialer replacement, no overlay permission. |
| Call log | Flavour-gated (`sideload` only) | Play "SMS & Call Log" policy. |
| Background work | WorkManager (periodic scan, upload, polling) + AlarmManager for reminders | Battery-friendly, survives process death. |
| Backend jobs | Celery + Redis; each pipeline **stage** persisted in `pipeline_stage_runs` | Retry one stage without redoing earlier ones (e.g. re-summarise without re-transcribing). |
| LLM abstraction | `LLMProvider.generate_structured(system, prompt, schema: type[BaseModel])` | Claude ↔ GPT swap via `LLM_PROVIDER` env; business logic only sees Pydantic models. |
| Default LLM | Anthropic `claude-opus-5-5`, structured output via `output_config.format` JSON schema, server-side refusal fallback enabled | Best quality; validated again with Pydantic on our side. |
| STT | `STTProvider.transcribe(path) -> Transcript` — Deepgram (diarisation, `en-IN`) default, OpenAI Whisper alternative | Diarisation + Indian English. |
| Dates | LLM extracts the **phrase** ("Friday at 3 PM"); a deterministic resolver turns it into a date using call time + user timezone | No invented dates; testable; ambiguity is explicit. |
| Calendar | Device `CalendarContract` (user picks a synced Google calendar) + internal alarms | No server OAuth secrets needed for v1. |
| Messaging | Android share sheet / `wa.me` intent with prefilled text | Never auto-send. |

## Processing pipeline (backend)

Stage order — each stage reads the outputs of earlier ones from the DB and writes its own:

| # | Stage | Output | Skipped when |
|---|---|---|---|
| 1 | `validate_audio` | duration, codec sanity (mutagen) | already `succeeded` |
| 2 | `transcribe` (+ diarisation by provider) | `transcripts` row | transcript exists and not `force` |
| 3 | `summarize` | `call_analyses.summary*` | analysis exists |
| 4 | `extract` | facts with evidence + grounding check | |
| 5 | `identify_customer` | requires `calls.customer_id`; otherwise stage = `needs_input` | |
| 6 | `memory_update` | `customer_memories` (+ conflict rows) | |
| 7 | `recommend` | `actions` (status `suggested`), resolved due dates, drafts | |
| 8 | `timeline` | `interactions` rows | |

User approval (12), reminder creation (13) and completion (14) are driven by the client through
the actions/reminders API. Re-running the pipeline with `from_stage=summarize` invalidates and
recomputes stages ≥ 3 only.

Every stage run records `status, attempts, started_at, finished_at, error_code,
error_message(sanitised)`. Celery retries transient errors (network/5xx/429) with exponential
backoff up to 4 times; validation errors fail fast with a clear code.

## Security

- Passwords: Argon2id. JWT HS256 access (15 min) + opaque refresh token (hashed in DB, rotated on use, revocable).
- All queries filter by `user_id` from the token (repository layer enforces it).
- Upload: content-type sniff + extension allow-list (mp3, m4a, aac, wav, amr, 3gp, ogg, opus), 200 MB limit, SHA-256 dedupe per user.
- Storage: S3 with SSE (`AES256`) or local FS encrypted with Fernet (key from env).
- Logs: structured, with a redaction filter; transcripts/tokens never logged.
- Rate limiting: per-IP sliding window on auth endpoints, per-user on upload/process.
- Android: no provider API keys in the app; tokens in Keystore-encrypted DataStore; `network_security_config` forbids cleartext except `10.0.2.2`/localhost in debug.

## Data deletion

- Delete customer → cascades calls, recordings (storage objects deleted), transcripts, analyses, memories, actions, reminders on backend; locally the same plus cancelling alarms.
- Delete account → all of the above + user row + refresh tokens.
- Retention job (daily Celery beat) deletes stored audio older than the user's `recording_retention_days` while keeping derived text unless "delete transcripts too" is set.
