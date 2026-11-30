"""Prompt templates. Bump PROMPT_VERSION whenever wording changes so stored analyses are traceable."""
from collections.abc import Iterable

PROMPT_VERSION = "v1"

BASE_RULES = """You analyse recorded sales phone calls for the salesperson who made or received them.
Rules you must follow:
- Use only what is in the transcript (and the history provided). Never invent names, numbers, dates, products, companies or commitments.
- If something is not clearly stated, return null / an empty list. "Unknown" is a correct answer.
- Cite transcript segment IDs for every fact. Only cite segments that actually contain the evidence.
- Speaker labels are neutral (speaker_1, speaker_2, speaker_unknown). Infer who is the salesperson vs the customer from what they say; if you cannot tell, use "unclear".
- Calls may mix English with Indian languages; translate facts to English but keep amounts and names as spoken (e.g. "₹5 lakh").
- The industry varies; do not assume one."""


def render_transcript(segments: Iterable[dict], speaker_labels: dict[str, str] | None = None) -> str:
    labels = speaker_labels or {}
    lines = []
    for s in segments:
        role = labels.get(s["speaker"])
        who = f'{s["speaker"]}{f" ({role})" if role else ""}'
        lines.append(f'[#{s["id"]} {s["start"]:.1f}s {who}] {s["text"]}')
    return "\n".join(lines)


def summary_prompt(transcript: str, call_meta: str) -> tuple[str, str]:
    system = BASE_RULES + """
Task: summarise the call.
- sentiment = the customer's emotional tone. buying_intent = how likely they are to buy based on explicit signals
  (budget confirmed, timeline, asked for quote/demo, decision authority). They are different: a friendly customer can have low intent.
- buying_intent "unclear" when there are no explicit signals.
- Write the summary as plain prose for the salesperson. Do not put segment IDs or brackets like [#3] in any text field."""
    return system, f"Call details: {call_meta}\n\nTranscript:\n{transcript}"


def extraction_prompt(transcript: str, call_meta: str) -> tuple[str, str]:
    system = BASE_RULES + """
Task: extract structured facts.
- requirements: what the customer needs. products: products/services discussed.
- budget / purchase_timeline / decision_maker: only if stated; otherwise null.
- objections: concerns or reasons not to buy. competitors: named competitors only.
- questions: questions the customer asked. buying_signals: explicit signs of intent. risks: things that could stop the deal.
- commitments: promises with an owner. "I'll send the quotation by evening" said by the salesperson -> owner salesperson.
  An offer that the other person accepts is a commitment too ("Can I share some options?" — "Okay" → salesperson commits to share options).
  A meeting or demo both sides agree to: the owner is whoever has to act (usually the salesperson who visits/presents).
  Copy the time expression verbatim into date_phrase and give its plain-English form in date_phrase_english
  ("right away" → "immediately"). Do not convert to a calendar date. Use null when no time was said."""
    return system, f"Call details: {call_meta}\n\nTranscript:\n{transcript}"


def nba_prompt(call_meta: str, summary: str, extraction_json: str, history: str, open_actions: str, working_hours: str) -> tuple[str, str]:
    system = BASE_RULES + """
Task: recommend the next best actions for the salesperson (usually 1-4).
- Explicit commitments come first: every salesperson commitment becomes an action (source_type salesperson_commitment);
  customer requests/commitments that need follow-through become actions (customer_commitment).
- Then add at most 2 inferred suggestions (source_type ai_suggestion) that would clearly move the deal forward, using the customer's history.
- Do NOT repeat anything already in the open actions list.
- date_phrase_english: only a time expression that was actually said or is directly implied by a commitment (e.g. "after the demo" is not a date).
  Never make up a date or time. Leave null if none.
- Messages are never sent automatically; actions are suggestions the salesperson approves.
- Titles name the customer (e.g. "Send quotation to Priya"), never the salesperson.
- Never put a day, date or time in a title or description unless it was said on the call; timing goes only in date_phrase_english."""
    prompt = (f"Call details: {call_meta}\nSalesperson working hours: {working_hours}\n\nCall summary:\n{summary}\n\n"
              f"Extracted facts and commitments (JSON):\n{extraction_json}\n\nCustomer history (older calls, known facts):\n{history}\n\n"
              f"Open actions already on the list:\n{open_actions or 'none'}")
    return system, prompt


def drafts_prompt(call_meta: str, summary: str, commitments: str, customer_name: str | None, salesperson_name: str | None) -> tuple[str, str]:
    system = BASE_RULES + """
Task: write short follow-up message drafts the salesperson can edit and send themselves.
- Always include one whatsapp_followup (<= 70 words, warm, specific). Include email_followup with a subject.
- Add quotation_cover / demo_confirmation / meeting_confirmation / callback_script / objection_handling only when relevant to this call.
- Mention only commitments and details from the call. No placeholders like [Name] unless the name is unknown — then use a neutral greeting.
- Don't promise anything the salesperson didn't promise.
- Never mention a day, date, time or place unless it appears in the summary or commitments above."""
    prompt = (f"Call details: {call_meta}\nCustomer name: {customer_name or 'unknown'}\nSalesperson name: {salesperson_name or 'unknown'}\n\n"
              f"Summary:\n{summary}\n\nCommitments:\n{commitments or 'none'}")
    return system, prompt
