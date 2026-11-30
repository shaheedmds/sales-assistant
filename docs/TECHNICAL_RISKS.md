# Technical Risks & Android Platform Constraints

Target device: Samsung Galaxy S23 — launched on Android 13 / One UI 5.1, upgradeable to
Android 14 (One UI 6), 15 (One UI 7) and 16 (One UI 8). App: `minSdk 29`, `targetSdk 35`.

Items marked **[DEVICE]** cannot be verified in the build container and must be checked on a
real S23. They are tracked in `DEVELOPMENT_STATUS.md`.

## 1. Permission analysis

| Permission / API | What it gives | Restrictions | Decision |
|---|---|---|---|
| `READ_CONTACTS` | Name, company, postal address for a number via `ContactsContract.PhoneLookup` | Dangerous runtime permission; no Play restriction | **Requested** during onboarding with rationale. App works without it (CRM-only lookup). |
| `READ_CALL_LOG` | Number, type, timestamp, duration of past calls | **Restricted by Google Play** "SMS & Call Log" policy: only default dialer/assistant/caller-ID handlers or an approved exception (e.g. enterprise CRM) may declare it. Needs a Play declaration form and review. | Declared **only in the `sideload` product flavour** (private beta distribution). The `play` flavour does not declare it and uses manual call entry + recording-derived calls. |
| `READ_PHONE_STATE` | Call state changes. Since Android 9 the phone number in `PHONE_STATE` broadcasts needs `READ_CALL_LOG` as well. | Without call log it only tells us "a call happened", no number. | **Not requested.** Live identification uses the Call Screening role instead. |
| `ROLE_CALL_SCREENING` (`CallScreeningService`, API 29+) | Number of incoming calls in real time; lets us post a "who is calling" notification | User must grant the role in a system dialog. Not a dialer replacement. Calls from saved contacts may not be delivered to a non-dialer screening app; outgoing-call delivery varies. **[DEVICE]** | **Used, optional.** We never block or reject calls — the service always responds "allow". |
| Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`, `takePersistableUriPermission`) | Read access to a user-chosen folder (e.g. `Recordings/Call`) that survives reboots | Android 11+ forbids picking the storage root, `Download/` root and `Android/data`. `Recordings/Call` is allowed. Grants can be revoked; we re-check on every scan. | **Primary** recording source. |
| `MANAGE_EXTERNAL_STORAGE` / `READ_MEDIA_AUDIO` | Broad file access | Play restricts "All files access"; `READ_MEDIA_AUDIO` covers MediaStore audio but Samsung call recordings are not reliably indexed as audio media **[DEVICE]** | **Not used.** SAF is narrower and policy-safe. |
| `POST_NOTIFICATIONS` (API 33+) | Reminder & caller notifications | Runtime permission | Requested in onboarding, explained. Reminders still visible in-app if denied. |
| `SCHEDULE_EXACT_ALARM` (API 31+) | Exact reminder alarms | Denied by default on Android 14+ for new installs; user grants in Settings. `USE_EXACT_ALARM` is Play-restricted to alarm/calendar apps. | Declared; we call `canScheduleExactAlarms()` and fall back to inexact `setWindow` (±10 min) and show a hint to enable exact alarms. |
| `WRITE_CALENDAR` / `READ_CALENDAR` | Insert/update/delete events in the user's Google calendar that is synced on device (`CalendarContract`) | Dangerous runtime permission | **Optional.** Avoids a server-side Google OAuth integration for v1. Internal reminders work without it. |
| `RECEIVE_BOOT_COMPLETED` | Re-arm alarms after reboot | Normal permission | Declared. |

**Default dialer:** never requested (`RoleManager.ROLE_DIALER` is not used).

## 2. Call recordings on Samsung

- Samsung Phone app can auto-record calls (region dependent — available in India). Files land in
  `Internal storage/Recordings/Call/` on One UI 4+ (older builds: `Internal storage/Call/`).
- **Confirmed on the target S23 (2026-11):** `Recordings/Call/Call <number or contact name>_<yyMMdd>_<HHmmss>.m4a`, e.g. `Call 9518298220_261029_064847.m4a`, `Call Flipkart …_…m4a`. Older files on the same phone use `Call recording …`. Both are covered by parser tests.
- File name pattern observed on older One UI builds: `Call recording <Contact name or number>_<yyMMdd>_<HHmmss>.m4a`
  (AAC in MP4). Some builds/regions use `<name>_<yyMMdd>_<HHmmss>.m4a` or `.amr`. The parser in
  `SamsungRecordingNameParser` accepts these and is unit-tested; unknown patterns fall back to
  file `lastModified` and require manual matching. **[DEVICE: confirm exact pattern on S23 / One UI 6–8]**
- The timestamp in the filename is the **call start** in device local time; `lastModified` is
  roughly the **call end**. Matching uses both.
- No API notifies us when a recording is written. `ContentObserver` on SAF tree URIs is not
  reliable for `ExternalStorageProvider`. Discovery therefore runs: (a) on app foreground,
  (b) periodic WorkManager job (15 min minimum, battery-friendly constraints), (c) a delayed
  one-off scan after the Call Screening service sees a call. Manual import and Share-to-app
  are always available.
- Android does not let third-party apps record calls themselves on modern versions. We don't try.

## 3. Recording ↔ call association

Scoring (see `RecordingMatcher`):

| Signal | Weight |
|---|---|
| Phone number parsed from filename equals call number (normalised E.164-ish, last 10 digits) | +0.45 |
| Contact name parsed from filename equals customer name (case/space-insensitive) | +0.30 |
| `|filenameTimestamp − call.start| ≤ 90 s` (decays linearly to 0 at 10 min) | up to +0.35 |
| `|audioDuration − call.duration| ≤ 5 s` (decays to 0 at 60 s) | up to +0.20 |
| `lastModified` within call window | +0.10 |

- Score ≥ 0.80 **and** best candidate leads runner-up by ≥ 0.15 → auto-associate (`AUTO` source, reversible).
- Otherwise → status `NEEDS_REVIEW`, candidates shown, user picks or creates a call/customer.
- Name-only matches never auto-associate when two customers share a name.

## 4. Other risks

| Risk | Impact | Mitigation |
|---|---|---|
| STT accuracy on Indian English, code-mixed Hindi/English, phone-line audio (8 kHz) | Wrong facts | Deepgram `nova-3` / `en-IN` with diarisation; Whisper fallback; transcripts editable; evidence links let users verify every fact. |
| LLM hallucination | Fake commitments/dates | Pydantic validation, evidence segment IDs required, lexical grounding check on numbers/amounts, deterministic date resolver, `unknown` allowed everywhere, user approval before any reminder. |
| Single-channel recording → diarisation errors | Commitments attributed to wrong party | Neutral `Speaker 1/2` labels; user can swap speaker roles; commitment owner marked `unclear` when diarisation confidence is low. |
| OEM battery optimisation kills background work | Late discovery | Work is idempotent and also runs on foreground; documentation for Samsung "Never sleeping apps". **[DEVICE]** |
| Persisted URI permission revoked / folder moved | Silent discovery failure | Every scan validates permission; surfaces a banner with "Re-select folder". |
| Large recordings (60 min ≈ 30 MB m4a) on mobile data | Cost/failure | Upload worker requires unmetered network by default (setting), chunk-free single PUT with resumable retry via WorkManager; backend limit 200 MB. |
| Legal: call-recording consent laws vary (one-party vs all-party) | Liability | Onboarding disclosure + per-import reminder in settings; we never record, only process files the user already has. |
| Play Store policy for call log | Rejection | Flavour split (`play` vs `sideload`). |
| Clock/timezone/DST changes | Wrong reminder times | Reminders stored as local date-time + IANA zone; instants recomputed on `TIMEZONE_CHANGED`; java.time handles DST gaps (shift forward). |
