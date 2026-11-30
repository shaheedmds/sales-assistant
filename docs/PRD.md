# Product Requirements — Sales Assistant (working name "Closer")

## 1. Problem

Individual salespeople make dozens of calls a day from their normal phone. What was promised on
those calls — a quotation by evening, a demo next Monday, a callback on Friday at 3 PM — lives in
their head, a notebook, or nowhere. Follow-ups slip, context is lost between calls, and the
customer has to repeat themselves.

## 2. Product promise

> Every customer conversation becomes structured knowledge. Every commitment becomes a trackable
> action. Every important follow-up has a reminder.

Workflow: **CALL → IDENTIFY → RECORDING IMPORT → TRANSCRIBE → UNDERSTAND → REMEMBER → RECOMMEND →
SCHEDULE → EXECUTE.**

## 3. Target users (v1, industry-agnostic)

B2B sales executives, BDRs, field sales reps, insurance agents, real-estate agents, freelance
sales consultants. No industry-specific logic is hard-coded; an `IndustryProfile` hook exists in
the AI prompt layer for later specialisation.

## 4. Platform scope

| In scope (v1) | Out of scope (v1) |
|---|---|
| Android (Kotlin, Compose), tested on Samsung Galaxy S23 | iOS |
| Python FastAPI backend | Team / manager dashboard |
| Works alongside the stock Samsung Phone app | Being a dialer, VoIP, in-app recording |
| Recordings imported from user-authorised folders | Automatic WhatsApp/email sending |

## 5. Functional requirements (summary — module detail in the master brief)

| # | Module | MVP must-have |
|---|---|---|
| M1 | Onboarding | 10-step flow, every optional step skippable, rationale before every permission |
| M2 | Caller identification | Contacts + CRM lookup; live incoming-call card via Call Screening role; unknown → provisional customer |
| M3 | Call tracking | Unified history, filters, search, manual call creation; call-log import only in the sideload flavour |
| M4 | Recording management | SAF folder, manual import, Share-to-app, metadata, SHA-256 dedupe, match scoring, manual match, playback, reprocess, delete |
| M5 | Speech-to-text | Provider abstraction (Deepgram `en-IN` w/ diarisation, OpenAI Whisper), timestamped segments, user-editable transcript |
| M6 | Call intelligence | Summary + evidence-backed structured extraction, sentiment ≠ intent, `unknown` over guessing |
| M7 | Customer memory | Personal CRM, timeline, fact memory with sources, conflict surfacing |
| M8 | Next Best Action | Grounded actions, dedupe vs pending, priority rules, accept/edit/dismiss/snooze, feedback log |
| M9 | Calendar & reminders | Deterministic date resolution, ambiguity flags, user confirmation, local alarms, device calendar |
| M10 | Suggested communication | Drafts for WhatsApp/email/etc, edit then Android share sheet |
| M11 | Home dashboard | "Today's Priorities" + counts, complete from dashboard |
| M12 | Insights | Metrics computed from stored data only |
| M13 | Settings & privacy | Working hours, retention, cloud toggle, export, delete customer/account |

## 6. Non-negotiable rules (product behaviour)

1. Never invent customer names, addresses, dates, or times. Unknown is a valid answer.
2. Never silently attach a recording to a customer when the match is uncertain.
3. Never upload audio unless cloud processing is enabled **and** the user triggered processing.
4. Never send a message on the user's behalf. Drafts go through the share sheet.
5. Never mark an operation successful unless it succeeded.
6. Explicit customer commitments outrank inferred suggestions.
7. Demo data is visibly labelled and removable in one tap; it is never mixed into real-data flows.

## 7. Success metrics (beta)

- ≥ 90 % of imported Samsung recordings auto-matched to the correct call/customer (or flagged for manual match — zero silent mismatches).
- ≥ 60 % of AI-suggested actions accepted or edited (vs dismissed).
- Median time from import to analysis < 3 min for a 10 min call.
- Zero confirmed cases of a hallucinated date/time becoming a reminder without user confirmation.

## 8. Acceptance criteria

The 15-step end-to-end flow in the master brief §12, plus graceful handling of: missing
recordings, unsupported audio, failed transcription, network failure, incorrect matching,
ambiguous dates, duplicate recordings, duplicate reminders, AI failure.
