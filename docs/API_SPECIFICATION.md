# API Specification (v1)

Base: `/api/v1`. JSON. Auth: `Authorization: Bearer <access JWT>` on every route except
`/auth/*` and `/health`. Live OpenAPI at `/docs` and `/openapi.json`.

Errors: `{"error": {"code": "string", "message": "human readable", "details": {...}}}` with
HTTP 400/401/403/404/409/413/415/422/429/500.

## Auth
| Method | Path | Body | Returns |
|---|---|---|---|
| POST | `/auth/register` | `{email, password(min 10), name, timezone}` | `TokenPair` 201 |
| POST | `/auth/login` | `{email, password}` | `TokenPair` |
| POST | `/auth/refresh` | `{refresh_token}` | `TokenPair` (old refresh revoked) |
| POST | `/auth/logout` | `{refresh_token}` | 204 |
| GET/PUT | `/me` | profile, timezone, working hours, cloud consent, retention | `User` |
| DELETE | `/me` | — | 204, deletes all data + stored audio |
| GET | `/me/export` | — | JSON export of all user data |

## Customers
`GET /customers?q=&status=&limit=&offset=` · `POST /customers` (client id optional; idempotent upsert if id exists for the user) · `GET/PUT/DELETE /customers/{id}` · `GET /customers/{id}/timeline` · `GET /customers/{id}/memory` · `POST /customers/{id}/memory/{memory_id}/resolve {keep: "this"|"other"|"both"}`

## Calls
`GET /calls?customer_id=&from=&to=&type=&q=` · `POST /calls` (idempotent by id) · `GET /calls/{id}` · `POST /calls/{id}/associate-customer {customer_id}` · `GET /calls/{id}/transcript` · `PUT /calls/{id}/transcript {segments, speaker_labels}` · `GET /calls/{id}/analysis` · `POST /calls/{id}/analyze {from_stage?}` · `GET /calls/{id}/pipeline` · `GET /calls/{id}/drafts` · `DELETE /calls/{id}` (also deletes stored audio)

Pipeline stages (in order; `from_stage` re-runs that stage and all later ones): `validate_audio, transcribe, summarize, extract, identify_customer, memory_update, recommend, drafts, timeline`.

## Recordings
| Method | Path | Notes |
|---|---|---|
| POST | `/recordings/upload` | multipart: `file`, `call_id`, `recording_id` (client id), `checksum_sha256`. 409 `duplicate_recording` if checksum exists (returns existing id). 413 > 200 MB. 415 unsupported. Requires `cloud_processing_enabled`. |
| GET | `/recordings` | list |
| GET | `/recordings/{id}` | metadata |
| POST | `/recordings/{id}/process` | optional `{from_stage}`; enqueue pipeline → 202 `{call_id, status}`; 403 without consent, 409 no call, 410 audio expired by retention |
| DELETE | `/recordings/{id}` | deletes object storage + row |

## Actions
`GET /actions?status=&customer_id=&due_before=` · `POST /actions` (manual; dedupe → 409 with existing) · `PUT /actions/{id}` (edit → feedback `edited`) · `POST /actions/{id}/accept` · `POST /actions/{id}/dismiss` · `POST /actions/{id}/snooze {until}` · `POST /actions/{id}/complete` (adds `task_completed` interaction) · `POST /actions/{id}/feedback {feedback_type, user_comment}`

## Reminders
`GET /reminders?status=` · `POST /reminders {action_id, local_date_time, zone_id, all_day}` (409 if an active reminder exists for the action) · `PUT /reminders/{id}` · `DELETE /reminders/{id}`

## Insights
`GET /insights/overview?days=30` → counts/durations/objection frequencies from stored data.

## Processing status values
`calls.processing_status`: `none → queued → processing → (needs_input | completed | failed)`.
Clients poll `GET /calls/{id}/pipeline` (Android `AnalysisSyncWorker`, 30 s → backoff).

## Contract tests
`backend/tests/test_contract_fixtures.py` writes real responses to `android/app/src/test/resources/contract/`; `ApiContractTest` (Android, pure JVM) decodes them with the app's DTOs.
