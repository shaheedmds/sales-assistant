# Free deployment: Render + Neon + Groq

Everything below is on free plans. Keys go into Render's dashboard — never into the app or the repo.

| Piece | Service | Free plan notes |
|---|---|---|
| API + AI processing | Render web service (`render.yaml`) | Sleeps after ~15 min idle; first request after that takes ~1 min |
| Database | Neon Postgres | 0.5 GB, doesn't expire |
| Transcription + analysis | Groq (`whisper-large-v3`, `openai/gpt-oss-120b`) | Rate-limited; the app waits and retries automatically |

Free-plan trade-off: Render's free disk is temporary, so uploaded audio may disappear when the server restarts.
Analysis runs right after upload, so this only matters for "Re-analyse" much later (the app then shows
"Uploaded audio is no longer stored" — upload again). Use S3/R2 storage to remove this limit.

## Steps
1. **Neon** — sign up at neon.tech → create a project (region near you, e.g. Singapore) → copy the connection string (`postgresql://…sslmode=require`).
2. **Groq** — console.groq.com → API Keys → create key.
3. **Render** — sign up with GitHub → New → **Blueprint** → choose this repository → Render reads `render.yaml`
   → paste `DATABASE_URL` (Neon) and `GROQ_API_KEY` → Deploy. Wait for "Live", then open `https://<service>.onrender.com/health` → `{"status":"ok"}`.
4. **Phone** — Settings (gear on Today) › Cloud account → Server address = your Render URL → Save → Create account
   → Settings › Privacy & data → turn on "Allow cloud AI processing".
5. Open a call → **Get summary & next steps**.

Switch to Claude later: set `LLM_PROVIDER=anthropic` and `ANTHROPIC_API_KEY` in Render (no app change).
