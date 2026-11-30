"""Idempotent, stage-by-stage processing pipeline for one call.

Each stage persists its own output and a `pipeline_stage_runs` row (status, attempts, timestamps,
sanitised error). Re-running skips stages that already succeeded, so e.g. a failed summary is retried
without transcribing the audio again. `from_stage` forces that stage and every later one to re-run.

Errors:
- transient (network, 5xx, rate limit, invalid model output) → StageRetry is raised so the worker retries
  with backoff; the stage stays `failed` with attempts counted until it succeeds or attempts run out.
- permanent (bad audio, refusal, missing configuration) → stage `failed`, call `failed`, no retry.
- missing user input (no customer linked) → stage `needs_input`, call `needs_input`.
"""
import json
import logging
from collections.abc import Callable
from datetime import datetime
from zoneinfo import ZoneInfo

from sqlalchemy import delete, func, select
from sqlalchemy.orm import Session

from app.ai import prompts
from app.ai.factory import ProviderConfigError, get_llm, get_stt
from app.ai.grounding import ground, ground_all
from app.ai.llm.base import LLMError
from app.ai.memory import ExistingFact, NewFact, merge
from app.ai.nba import FeedbackStats, finalize
from app.ai.schemas import DraftsOutput, ExtractionOutput, NBAOutput, SummaryOutput
from app.ai.stt.base import STTError
from app.core.database import utcnow
from app.integrations.storage import StorageError, get_storage
from app.models import (
    Action,
    AIFeedback,
    Call,
    CallAnalysis,
    Customer,
    CustomerMemory,
    Draft,
    ExtractedFact,
    Interaction,
    PipelineStageRun,
    Recording,
    Transcript,
    User,
)
from app.models.enums import (
    OPEN_ACTION_STATUSES,
    ActionStatus,
    ActionType,
    BuyingIntent,
    FeedbackType,
    InteractionType,
    MemoryValidity,
    ProcessingStatus,
    RecordingStatus,
    Sentiment,
    StageStatus,
)
from app.services.audio import AudioValidationError, inspect_audio

log = logging.getLogger("pipeline")

STAGES = ["validate_audio", "transcribe", "summarize", "extract", "identify_customer", "memory_update", "recommend", "drafts", "timeline"]


class StageRetry(Exception):
    """Raised for transient failures; the worker should retry the pipeline later."""

    def __init__(self, stage: str, code: str, message: str):
        super().__init__(f"{stage}: {message}")
        self.stage, self.code = stage, code


class StageFailed(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


class NeedsInput(Exception):
    pass


class PipelineRunner:
    def __init__(self, db: Session, call_id: str, max_attempts: int = 4):
        self.db = db
        self.call_id = call_id
        self.max_attempts = max_attempts
        self.handlers: dict[str, Callable[[], None]] = {
            "validate_audio": self._validate_audio, "transcribe": self._transcribe, "summarize": self._summarize,
            "extract": self._extract, "identify_customer": self._identify_customer, "memory_update": self._memory_update,
            "recommend": self._recommend, "drafts": self._drafts, "timeline": self._timeline,
        }

    # ------------------------------------------------------------------ orchestration
    def reset_from(self, from_stage: str) -> None:
        if from_stage not in STAGES:
            raise ValueError(f"unknown stage {from_stage}")
        later = STAGES[STAGES.index(from_stage):]
        for run in self.db.scalars(select(PipelineStageRun).where(PipelineStageRun.call_id == self.call_id, PipelineStageRun.stage.in_(later))):
            run.status, run.attempts, run.error_code, run.error_message = StageStatus.pending, 0, None, None
        self.db.commit()

    def run(self) -> ProcessingStatus:
        call = self._call()
        call.processing_status = ProcessingStatus.processing
        self._recording().processing_status = RecordingStatus.processing
        self.db.commit()
        for stage in STAGES:
            run = self._stage_row(stage)
            if run.status == StageStatus.succeeded:
                continue
            run.status, run.started_at, run.attempts = StageStatus.running, utcnow(), run.attempts + 1
            run.error_code = run.error_message = None
            self.db.commit()
            try:
                self.handlers[stage]()
            except NeedsInput as e:
                self.db.rollback()
                return self._finish(stage, StageStatus.needs_input, ProcessingStatus.needs_input, "needs_input", str(e))
            except StageFailed as e:
                self.db.rollback()
                return self._finish(stage, StageStatus.failed, ProcessingStatus.failed, e.code, str(e))
            except (LLMError, STTError) as e:
                self.db.rollback()
                if e.retryable and self._stage_row(stage).attempts < self.max_attempts:
                    self._finish(stage, StageStatus.failed, ProcessingStatus.processing, e.code, str(e))
                    raise StageRetry(stage, e.code, str(e)) from e
                return self._finish(stage, StageStatus.failed, ProcessingStatus.failed, e.code, str(e))
            except ProviderConfigError as e:
                self.db.rollback()
                return self._finish(stage, StageStatus.failed, ProcessingStatus.failed, "not_configured", str(e))
            except Exception as e:  # unexpected bug: record it, don't pretend success
                self.db.rollback()
                log.exception("stage crashed", extra={"call_id": self.call_id, "stage": stage})
                return self._finish(stage, StageStatus.failed, ProcessingStatus.failed, "internal_error", f"Unexpected error ({type(e).__name__})")
            run = self._stage_row(stage)
            run.status, run.finished_at = StageStatus.succeeded, utcnow()
            self.db.commit()
            log.info("stage ok", extra={"call_id": self.call_id, "stage": stage})
        call = self._call()
        call.processing_status = ProcessingStatus.completed
        self._recording().processing_status = RecordingStatus.completed
        self.db.commit()
        return ProcessingStatus.completed

    def _finish(self, stage: str, stage_status: StageStatus, call_status: ProcessingStatus, code: str, message: str) -> ProcessingStatus:
        run = self._stage_row(stage)
        run.status, run.finished_at, run.error_code, run.error_message = stage_status, utcnow(), code, message[:500]
        call = self._call()
        call.processing_status = call_status
        if call_status == ProcessingStatus.failed:
            self._recording().processing_status = RecordingStatus.failed
        self.db.commit()
        log.warning("stage stopped", extra={"call_id": self.call_id, "stage": stage, "status": str(stage_status)})
        return call_status

    # ------------------------------------------------------------------ helpers
    def _call(self) -> Call:
        call = self.db.get(Call, self.call_id)
        if call is None:
            raise StageFailed("not_found", "Call no longer exists")
        return call

    def _recording(self) -> Recording:
        rec = self.db.scalar(select(Recording).where(Recording.call_id == self.call_id).order_by(Recording.created_at.desc()))
        if rec is None:
            raise StageFailed("no_recording", "This call has no uploaded recording")
        return rec

    def _user(self) -> User:
        return self.db.get(User, self._call().user_id)

    def _stage_row(self, stage: str) -> PipelineStageRun:
        row = self.db.scalar(select(PipelineStageRun).where(PipelineStageRun.call_id == self.call_id, PipelineStageRun.stage == stage))
        if row is None:
            row = PipelineStageRun(call_id=self.call_id, stage=stage, status=StageStatus.pending, attempts=0)
            self.db.add(row)
            self.db.flush()
        return row

    def _transcript(self) -> Transcript:
        t = self.db.scalar(select(Transcript).where(Transcript.call_id == self.call_id))
        if t is None:
            raise StageFailed("no_transcript", "Transcript missing; re-run from transcription")
        return t

    def _analysis(self) -> CallAnalysis:
        a = self.db.scalar(select(CallAnalysis).where(CallAnalysis.call_id == self.call_id))
        if a is None:
            raise StageFailed("no_analysis", "Summary missing; re-run from summarisation")
        return a

    def _local_start(self) -> datetime:
        tz = ZoneInfo(self._user().timezone or "UTC")
        return self._call().start_time.astimezone(tz)

    def _call_meta(self) -> str:
        call, local = self._call(), self._local_start()
        dur = f"{call.duration_sec // 60} min {call.duration_sec % 60} s" if call.duration_sec else "unknown duration"
        cust = self.db.get(Customer, call.customer_id) if call.customer_id else None
        who = f"Customer: {cust.name}" + (f" ({cust.company})" if cust and cust.company else "") if cust else "Customer: not yet identified"
        me = self._user().name or "unknown"
        return (f"{call.call_type.value} call on {local.strftime('%A %d %B %Y at %I:%M %p')} ({local.tzname()}), {dur}. "
                f"{who}. Salesperson (the app user): {me}. Refer to the customer by name; never address actions to the salesperson.")

    def _segments(self) -> list[dict]:
        return self._transcript().segments

    def _rendered(self) -> str:
        t = self._transcript()
        return prompts.render_transcript(t.segments, t.speaker_labels)

    # ------------------------------------------------------------------ stages
    def _validate_audio(self) -> None:
        rec = self._recording()
        data = self._load_audio(rec)
        try:
            info = inspect_audio(data)
        except AudioValidationError as e:
            raise StageFailed(e.code, e.message) from e
        rec.format = info.format
        if info.duration_ms:
            rec.duration_ms = info.duration_ms
            if info.duration_ms < 2000:
                raise StageFailed("too_short", "The recording is shorter than 2 seconds")

    def _load_audio(self, rec: Recording) -> bytes:
        """Audio can vanish (temporary disk on free hosting, retention). Say so clearly and forget the
        key, so the app re-uploads the file instead of failing the same way forever."""
        try:
            if not rec.cloud_storage_key:
                raise StorageError("no key")
            return get_storage().get(rec.cloud_storage_key)
        except StorageError as e:
            rec.cloud_storage_key = None
            self.db.commit()
            raise StageFailed("audio_missing", "The server no longer has this recording's audio. Tap Try again to upload it again.") from e

    def _transcribe(self) -> None:
        if self.db.scalar(select(Transcript).where(Transcript.call_id == self.call_id)) is not None:
            return  # idempotent: never transcribe twice (and never overwrite user corrections)
        rec = self._recording()
        from app.services.audio import CONTENT_TYPES
        data = self._load_audio(rec)
        language = (self._user().preferences or {}).get("ai_language", "en-IN")
        stt = get_stt()
        if stt.name != "scripted":
            from app.services.transcode import to_mp3_16k
            data, content_type = to_mp3_16k(data, rec.duration_ms), "audio/mpeg"
        else:
            content_type = CONTENT_TYPES.get(rec.format, "application/octet-stream")
        result = stt.transcribe(data, content_type, language)
        segs = [s.model_dump() for s in result.segments]
        self.db.add(Transcript(call_id=self.call_id, full_text=result.full_text, language=result.language, provider=result.provider,
                               diarized=result.diarized, segments=segs, speaker_labels={}))

    def _summarize(self) -> None:
        llm = get_llm()
        system, prompt = prompts.summary_prompt(self._rendered(), self._call_meta())
        out = llm.generate_structured(system, prompt, SummaryOutput, max_tokens=4000)
        a = self.db.scalar(select(CallAnalysis).where(CallAnalysis.call_id == self.call_id))
        if a is None:
            a = CallAnalysis(call_id=self.call_id, summary=out.summary)
            self.db.add(a)
        a.summary, a.discussion_points, a.call_outcome = out.summary, out.discussion_points, out.call_outcome
        a.sentiment, a.buying_intent = Sentiment(out.sentiment), BuyingIntent(out.buying_intent)
        a.model, a.prompt_version = f"{llm.name}:{llm.model}", prompts.PROMPT_VERSION
        a.structured_output = {**(a.structured_output or {}), "summary": out.model_dump()}

    def _extract(self) -> None:
        system, prompt = prompts.extraction_prompt(self._rendered(), self._call_meta())
        out = get_llm().generate_structured(system, prompt, ExtractionOutput, max_tokens=8000)
        segs = {s["id"]: s for s in self._segments()}
        a = self._analysis()

        def many(items):
            return [g for g in ground_all(items, segs)]

        grounded = {
            "requirements": many(out.requirements), "products": many(out.products), "objections": many(out.objections),
            "competitors": many(out.competitors), "questions": many(out.questions), "buying_signals": many(out.buying_signals),
            "risks": many(out.risks),
        }
        singles = {"budget": ground(out.budget, segs), "purchase_timeline": ground(out.purchase_timeline, segs), "decision_maker": ground(out.decision_maker, segs)}
        commitments = []
        for c in out.commitments:
            ids = [i for i in c.segment_ids if i in segs]
            if not ids:
                continue  # an uncited "commitment" is dropped
            commitments.append({"owner": c.owner, "description": c.description, "date_phrase": c.date_phrase,
                                "date_phrase_english": c.date_phrase_english, "segment_ids": ids, "confidence": c.confidence})

        self.db.execute(delete(ExtractedFact).where(ExtractedFact.call_id == self.call_id))
        typemap = {"requirements": "requirement", "products": "product", "objections": "objection", "competitors": "competitor",
                   "questions": "question", "buying_signals": "buying_signal", "risks": "risk"}
        for k, facts in grounded.items():
            for g in facts:
                self.db.add(ExtractedFact(call_id=self.call_id, extraction_type=typemap[k], value=g.value, segment_ids=g.segment_ids,
                                          start_sec=g.start_sec, end_sec=g.end_sec, confidence=g.confidence, grounded=g.grounded))
        for k, g in singles.items():
            if g:
                self.db.add(ExtractedFact(call_id=self.call_id, extraction_type=k, value=g.value, segment_ids=g.segment_ids,
                                          start_sec=g.start_sec, end_sec=g.end_sec, confidence=g.confidence, grounded=g.grounded))

        a.requirements = [g.as_dict("requirement") for g in grounded["requirements"]]
        a.objections = [g.as_dict("objection") for g in grounded["objections"]]
        a.buying_signals = [g.as_dict("buying_signal") for g in grounded["buying_signals"]]
        a.commitments = commitments
        a.structured_output = {
            **(a.structured_output or {}),
            "extraction": {k: [g.as_dict(typemap[k]) for g in v] for k, v in grounded.items()}
            | {k: (g.as_dict(k) if g else None) for k, g in singles.items()} | {"commitments": commitments},
        }

    def _identify_customer(self) -> None:
        call = self._call()
        if call.customer_id is None:
            raise NeedsInput("Link this call to a customer to build their history and next actions")

    def _memory_update(self) -> None:
        call = self._call()
        ex = (self._analysis().structured_output or {}).get("extraction", {})
        new: list[NewFact] = []
        for key, cat in (("products", "product"), ("competitors", "competitor"), ("requirements", "requirement"), ("objections", "objection")):
            for f in ex.get(key, []):
                new.append(NewFact(cat, f["value"], f["confidence"], f["segment_ids"], f["grounded"]))
        for key in ("budget", "purchase_timeline", "decision_maker"):
            if f := ex.get(key):
                new.append(NewFact(key, f["value"], f["confidence"], f["segment_ids"], f["grounded"]))

        # Idempotency: forget what an earlier run of THIS call added before merging again.
        self.db.execute(delete(CustomerMemory).where(CustomerMemory.customer_id == call.customer_id, CustomerMemory.source_call_id == self.call_id))
        self.db.flush()
        rows = self.db.scalars(select(CustomerMemory).where(CustomerMemory.customer_id == call.customer_id)).all()
        existing = [ExistingFact(r.id, r.category, r.value_key, r.normalized_value, r.fact, r.confidence, r.validity_status, r.observed_at) for r in rows]
        changes = merge(existing, new, self.call_id, call.start_time)
        by_id = {r.id: r for r in rows}
        for mid, fields in changes.to_update:
            for k, v in fields.items():
                setattr(by_id[mid], k, v)
        for row in changes.to_insert:
            self.db.add(CustomerMemory(customer_id=call.customer_id, **row))

        # Fill empty profile fields only — never overwrite what the user entered.
        cust = self.db.get(Customer, call.customer_id)
        if cust:
            if not cust.budget and ex.get("budget") and ex["budget"]["grounded"]:
                cust.budget = ex["budget"]["value"]
            if not cust.purchase_timeline and ex.get("purchase_timeline") and ex["purchase_timeline"]["grounded"]:
                cust.purchase_timeline = ex["purchase_timeline"]["value"]
            products = list(cust.products_of_interest or [])
            for p in ex.get("products", []):
                if p["grounded"] and p["value"].lower() not in {x.lower() for x in products}:
                    products.append(p["value"])
            cust.products_of_interest = products[:20]

    def history_context(self, customer_id: str, limit_calls: int = 5) -> str:
        """Customer history for the NBA prompt: earlier call summaries + active memory facts."""
        prior = self.db.execute(
            select(Call.start_time, CallAnalysis.summary).join(CallAnalysis, CallAnalysis.call_id == Call.id)
            .where(Call.customer_id == customer_id, Call.id != self.call_id).order_by(Call.start_time.desc()).limit(limit_calls)
        ).all()
        facts = self.db.scalars(select(CustomerMemory).where(CustomerMemory.customer_id == customer_id,
                                                             CustomerMemory.validity_status.in_([MemoryValidity.active, MemoryValidity.conflicting]))).all()
        lines = [f"- {t.date().isoformat()}: {s}" for t, s in prior] or ["- no earlier analysed calls"]
        lines.append("Known facts:")
        lines += [f"- {f.fact}{' (CONFLICTING — unresolved)' if f.validity_status == MemoryValidity.conflicting else ''}" for f in facts] or ["- none"]
        return "\n".join(lines)

    def _recommend(self) -> None:
        call, a, user = self._call(), self._analysis(), self._user()
        # Idempotency: drop suggestions from an earlier run of this call that the user hasn't acted on.
        self.db.execute(delete(Action).where(Action.call_id == self.call_id, Action.status == ActionStatus.suggested))
        self.db.flush()
        open_rows = self.db.scalars(select(Action).where(Action.customer_id == call.customer_id, Action.status.in_(OPEN_ACTION_STATUSES))).all()
        open_pairs = [(r.action_type.value, r.title) for r in open_rows]
        extraction = (a.structured_output or {}).get("extraction", {})
        wh = user.working_hours or {}
        system, prompt = prompts.nba_prompt(
            self._call_meta(), a.summary, json.dumps(extraction, ensure_ascii=False), self.history_context(call.customer_id),
            "\n".join(f"- [{t}] {title}" for t, title in open_pairs), f"{wh.get('start', '09:30')}–{wh.get('end', '18:30')}, days {wh.get('days', [])}",
        )
        out = get_llm().generate_structured(system, prompt, NBAOutput, max_tokens=6000)
        final = finalize(out.actions, call_local_start=self._local_start(), intent=a.buying_intent.value,
                         valid_segment_ids={s["id"] for s in self._segments()}, open_actions=open_pairs, feedback=self.feedback_stats(user.id))
        for f in final:
            self.db.add(Action(
                user_id=user.id, customer_id=call.customer_id, call_id=self.call_id, title=f.title, description=f.description, reason=f.reason,
                priority=f.priority, action_type=ActionType(f.action_type), source_type=f.source_type, due_date=f.due_date, due_time=f.due_time,
                date_phrase=f.date_phrase, date_ambiguous=f.date_ambiguous, expected_outcome=f.expected_outcome, confidence=f.confidence,
                status=ActionStatus.suggested, requires_approval=True, dedupe_key=f.dedupe_key, evidence_segment_ids=f.evidence_segment_ids,
            ))

    def feedback_stats(self, user_id: str) -> dict[str, FeedbackStats]:
        rows = self.db.execute(
            select(Action.action_type, AIFeedback.feedback_type, func.count()).join(Action, Action.id == AIFeedback.action_id)
            .where(Action.user_id == user_id, AIFeedback.feedback_type.in_([FeedbackType.accepted, FeedbackType.rejected, FeedbackType.edited, FeedbackType.completed]))
            .group_by(Action.action_type, AIFeedback.feedback_type)
        ).all()
        stats: dict[str, FeedbackStats] = {}
        for atype, ftype, n in rows:
            s = stats.setdefault(atype.value, FeedbackStats(0, 0))
            s.total += n
            if ftype == FeedbackType.rejected:
                s.rejected += n
        return stats

    def _drafts(self) -> None:
        call, a, user = self._call(), self._analysis(), self._user()
        cust = self.db.get(Customer, call.customer_id) if call.customer_id else None
        commitments = "\n".join(f"- {c['owner']}: {c['description']}" + (f" ({c['date_phrase']})" if c.get("date_phrase") else "") for c in a.commitments or [])
        system, prompt = prompts.drafts_prompt(self._call_meta(), a.summary, commitments, cust.name if cust else None, user.name or None)
        out = get_llm().generate_structured(system, prompt, DraftsOutput, max_tokens=3000)
        self.db.execute(delete(Draft).where(Draft.call_id == self.call_id))
        for d in out.drafts[:6]:
            self.db.add(Draft(call_id=self.call_id, customer_id=call.customer_id, kind=d.kind, subject=d.subject, body=d.body.strip()))

    def _timeline(self) -> None:
        call, a = self._call(), self._analysis()
        exists = self.db.scalar(select(Interaction).where(Interaction.call_id == self.call_id, Interaction.interaction_type == InteractionType.ai_summary))
        if exists:
            exists.description = a.summary
        else:
            self.db.add(Interaction(customer_id=call.customer_id, call_id=self.call_id, interaction_type=InteractionType.ai_summary,
                                    description=a.summary, interaction_date=call.start_time, source="ai"))
        cust = self.db.get(Customer, call.customer_id)
        if cust and (cust.last_interaction_at is None or cust.last_interaction_at < call.start_time):
            cust.last_interaction_at = call.start_time
