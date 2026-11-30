"""Groq (free tier available) via its OpenAI-compatible Chat Completions endpoint, strict JSON schema output.
Default model openai/gpt-oss-120b. Free-tier rate limits surface as 429 → transient → pipeline retries with backoff."""
import openai

from app.ai.llm.base import LLMError, LLMInvalidOutput, LLMProvider, LLMTransientError

GROQ_BASE_URL = "https://api.groq.com/openai/v1"


class GroqProvider(LLMProvider):
    name = "groq"

    def __init__(self, api_key: str, model: str = "openai/gpt-oss-120b", timeout: float = 180.0):
        self.model = model
        self.client = openai.OpenAI(api_key=api_key, base_url=GROQ_BASE_URL, timeout=timeout, max_retries=2)

    def _complete_json(self, system: str, prompt: str, schema: dict, schema_name: str, max_tokens: int) -> str:
        try:
            r = self.client.chat.completions.create(
                model=self.model,
                messages=[{"role": "system", "content": system}, {"role": "user", "content": prompt}],
                response_format={"type": "json_schema", "json_schema": {"name": schema_name, "schema": schema, "strict": True}},
                max_completion_tokens=max_tokens,
            )
        except openai.RateLimitError as e:
            raise LLMTransientError("Groq rate limit (free tier)", code="rate_limited") from e
        except openai.APIConnectionError as e:
            raise LLMTransientError("Could not reach Groq", code="network") from e
        except openai.InternalServerError as e:
            raise LLMTransientError("Groq server error", code="provider_5xx") from e
        except openai.APIStatusError as e:
            detail = (e.body or {}).get("error", {}) if isinstance(e.body, dict) else {}
            msg = str(detail.get("message") or getattr(e, "message", "") or e)[:300]
            # Free tier: tokens-per-minute limits come back as 413/429 "rate_limit_exceeded" — wait and retry.
            if e.status_code in (413, 429) or detail.get("code") == "rate_limit_exceeded" or "rate limit" in msg.lower():
                raise LLMTransientError(f"Groq rate limit: {msg}", code="rate_limited") from e
            raise LLMError(f"Groq error {e.status_code}: {msg}", code="provider_error") from e
        choice = r.choices[0]
        if choice.finish_reason == "length":
            raise LLMInvalidOutput("Output was truncated", code="truncated")
        if getattr(choice.message, "refusal", None):
            from app.ai.llm.base import LLMRefusal
            raise LLMRefusal("The model declined to process this conversation", code="refusal")
        if not choice.message.content:
            raise LLMInvalidOutput("Empty model output", code="empty")
        return choice.message.content
