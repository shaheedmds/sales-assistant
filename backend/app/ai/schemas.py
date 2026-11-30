"""Structured outputs requested from the LLM. Everything is validated with Pydantic before use.
Optional values are `None` (= unknown); the model is told never to guess."""
from typing import Literal

from pydantic import BaseModel, Field

SentimentLit = Literal["positive", "neutral", "negative", "mixed", "unknown"]
IntentLit = Literal["high", "medium", "low", "unclear"]
ActionTypeLit = Literal["call", "send_quote", "meeting", "demo", "message", "email", "task", "other"]
SourceLit = Literal["customer_commitment", "salesperson_commitment", "ai_suggestion"]
DraftKindLit = Literal["whatsapp_followup", "email_followup", "quotation_cover", "demo_confirmation", "callback_script", "meeting_confirmation", "objection_handling"]


class SummaryOutput(BaseModel):
    summary: str = Field(description="3-5 sentence factual summary. No speculation.")
    discussion_points: list[str]
    call_outcome: str | None = Field(description="What was agreed / where things stand; null if unclear")
    sentiment: SentimentLit = Field(description="How the customer felt during the call")
    buying_intent: IntentLit = Field(description="How likely the customer is to buy, from explicit signals only. Independent of sentiment.")
    intent_rationale: str | None


class FactOut(BaseModel):
    value: str = Field(description="Concise fact in English, using the customer's numbers/names exactly")
    segment_ids: list[int] = Field(description="IDs of transcript segments that state this fact")
    confidence: float = Field(ge=0, le=1)


class CommitmentOut(BaseModel):
    owner: Literal["customer", "salesperson", "unclear"]
    description: str
    date_phrase: str | None = Field(description="The time expression exactly as said, or null if none")
    date_phrase_english: str | None = Field(description="The same time expression in plain English (e.g. 'tomorrow at 3 PM'), or null")
    segment_ids: list[int]
    confidence: float = Field(ge=0, le=1)


class ExtractionOutput(BaseModel):
    requirements: list[FactOut]
    products: list[FactOut]
    budget: FactOut | None
    purchase_timeline: FactOut | None
    decision_maker: FactOut | None
    objections: list[FactOut]
    competitors: list[FactOut]
    questions: list[FactOut]
    buying_signals: list[FactOut]
    risks: list[FactOut]
    commitments: list[CommitmentOut]


class ActionOut(BaseModel):
    title: str = Field(description="Imperative, specific, <= 80 chars")
    description: str | None
    reason: str = Field(description="Why this action, grounded in the call or history")
    action_type: ActionTypeLit
    source_type: SourceLit
    date_phrase_english: str | None = Field(description="When it should happen, ONLY if stated or directly implied by a commitment; else null")
    expected_outcome: str | None
    confidence: float = Field(ge=0, le=1)
    evidence_segment_ids: list[int]


class NBAOutput(BaseModel):
    actions: list[ActionOut]


class DraftOut(BaseModel):
    kind: DraftKindLit
    subject: str | None
    body: str


class DraftsOutput(BaseModel):
    drafts: list[DraftOut]
