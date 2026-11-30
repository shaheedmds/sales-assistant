"""GPT via the official OpenAI SDK (Responses API, strict JSON schema)."""
import openai

from app.ai.llm.base import LLMError, LLMInvalidOutput, LLMProvider, LLMRefusal, LLMTransientError


class OpenAIProvider(LLMProvider):
    name = "openai"

    def __init__(self, api_key: str, model: str, timeout: float = 180.0):
        if not model:
            raise ValueError("OPENAI_MODEL must be set when LLM_PROVIDER=openai")
        self.model = model
        self.client = openai.OpenAI(api_key=api_key, timeout=timeout, max_retries=2)

    def _complete_json(self, system: str, prompt: str, schema: dict, schema_name: str, max_tokens: int) -> str:
        try:
            resp = self.client.responses.create(
                model=self.model,
                instructions=system,
                input=prompt,
                max_output_tokens=max_tokens,
                text={"format": {"type": "json_schema", "name": schema_name, "schema": schema, "strict": True}},
                store=False,
            )
        except openai.RateLimitError as e:
            raise LLMTransientError("OpenAI rate limit", code="rate_limited") from e
        except openai.APIConnectionError as e:
            raise LLMTransientError("Could not reach OpenAI", code="network") from e
        except openai.InternalServerError as e:
            raise LLMTransientError("OpenAI server error", code="provider_5xx") from e
        except openai.APIStatusError as e:
            raise LLMError(f"OpenAI error {e.status_code}", code="provider_error") from e

        for item in getattr(resp, "output", []) or []:
            for c in getattr(item, "content", []) or []:
                if getattr(c, "type", None) == "refusal":
                    raise LLMRefusal("The model declined to process this conversation", code="refusal")
        if getattr(resp, "status", None) == "incomplete":
            raise LLMInvalidOutput("Output was truncated", code="truncated")
        text = resp.output_text
        if not text:
            raise LLMInvalidOutput("Empty model output", code="empty")
        return text
