# Sales Assistant

An Android-first personal sales assistant that turns phone conversations into structured customer
knowledge, trackable commitments and reminders — working **alongside** the phone's own dialer and
its call recordings.

> CALL → IDENTIFY → RECORDING IMPORT → TRANSCRIBE → UNDERSTAND → REMEMBER → RECOMMEND → SCHEDULE → EXECUTE

```
sales-assistant/
├── android/            Kotlin · Jetpack Compose · Material 3 · Hilt · Room+SQLCipher · WorkManager
├── backend/            Python · FastAPI · SQLAlchemy · Alembic · PostgreSQL · Celery+Redis · S3
└── docs/               PRD, architecture, schema, API, roadmap, risks, development status
```

Start with [`docs/DEVELOPMENT_STATUS.md`](docs/DEVELOPMENT_STATUS.md) — what works, what was verified
and how, what is blocked, and what still needs a real Galaxy S23.

## Android

Requirements: JDK 17+, Android SDK 35 (`local.properties` → `sdk.dir=…`).

```bash
cd android
./gradlew assemblePlayDebug        # Play-policy build (no call-log permission)
./gradlew assembleSideloadDebug    # private beta build (optional call-log import, appId suffix .beta)
./gradlew testPlayDebugUnitTest    # JVM + Robolectric tests
adb install app/build/outputs/apk/sideload/debug/app-sideload-debug.apk
```

The backend URL defaults to `http://10.0.2.2:8000/` (emulator → host). On a phone, either set the
server address in **Settings › Cloud account** (HTTPS required for non-local hosts) or use
`adb reverse tcp:8000 tcp:8000` and `http://127.0.0.1:8000`.

## Backend

```bash
cd backend
python -m venv .venv && .venv/bin/pip install -r requirements-dev.txt
cp .env.example .env                     # add JWT_SECRET, STORAGE_ENCRYPTION_KEY and provider keys
.venv/bin/alembic upgrade head
.venv/bin/uvicorn app.main:app --reload  # API docs at http://localhost:8000/docs
.venv/bin/celery -A app.workers.celery_app worker -l INFO
.venv/bin/pytest                         # 80 tests; set TEST_DATABASE_URL to run them on PostgreSQL
```

Or everything in containers: `docker compose up --build` (API, worker, beat, PostgreSQL, Redis, MinIO).

For development without Redis/Celery set `TASK_MODE=inline`.

## AI providers

| Purpose | Default | Alternative | Config |
|---|---|---|---|
| LLM (summary, extraction, next actions, drafts) | Anthropic `claude-opus-5-5` | OpenAI (`OPENAI_MODEL`) | `LLM_PROVIDER` |
| Speech-to-text | Deepgram `nova-2`, `en-IN`, diarisation | OpenAI Whisper (no diarisation, ≤25 MB) | `STT_PROVIDER` |

Keys live only on the server. The Android app never sees them.

Evaluation: `python -m evals.run_eval dates` (offline) and `python -m evals.run_eval llm` (real API calls).
