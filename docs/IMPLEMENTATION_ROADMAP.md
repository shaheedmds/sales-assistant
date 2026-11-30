# Implementation Roadmap

| Phase | Scope | Exit criteria |
|---|---|---|
| 0 | Inspection, docs, toolchain | Docs committed; SDK + venv available |
| 1 | Android foundation: Gradle, Hilt, Room/SQLCipher, design system, navigation (5 tabs), onboarding, settings, customers CRUD, dashboard, clearly-labelled demo data | `assembleDebug` green, unit + Robolectric tests green |
| 2 | **Recording ingestion PoC**: SAF folder + persisted grant, scan worker, manual import, Share-to-app, metadata (MediaMetadataRetriever), SHA-256 dedupe, Samsung filename parser, matcher, manual match UI, Media3 playback | Tests green; **[DEVICE]** import + play real S23 recordings |
| 3 | Backend foundation: FastAPI, auth, models, Alembic, storage, upload, Celery, Android API client + upload worker | API tests green on SQLite and PostgreSQL; migration applies |
| 4 | AI: STT providers, transcript storage/edit, summariser, evidence-backed extraction + grounding, call detail tabs | Validation tests + eval harness |
| 5 | Customer memory: timeline, memory facts, conflict detection/resolution | Tests |
| 6 | Next Best Action: generation, dedupe, priority rules, deterministic date resolution, approval + feedback | Tests incl. date eval set |
| 7 | Reminders: AlarmManager, notifications, snooze/reschedule/complete, boot + TZ re-arm, CalendarContract | Robolectric tests |
| 8 | Hardening: device matrix, battery, AI eval run with real provider keys, security review, beta build | Signed private beta APK |
