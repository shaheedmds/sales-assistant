"""Claude via the official Anthropic SDK, with JSON-schema structured output and server-side refusal fallback."""
import anthropic

from app.ai.llm.base import LLMError, LLMInvalidOutput, LLMProvider, LLMRefusal, LLMTransientError


class AnthropicProvider(LLMProvider):
    name = "anthropic"

    def __init__(self, api_key: str, model: str = "claude-opus-5-5", timeout: float = 180.0, effort: str = "medium"):
        self.model = model
        self.effort = effort
        self.client = anthropic.Anthropic(api_key=api_key, timeout=timeout, max_retries=2)

    def _complete_json(self, system: str, prompt: str, schema: dict, schema_name: str, max_tokens: int) -> str:
        try:
            # Streaming avoids HTTP timeouts on long transcripts; get_final_message() assembles the result.
            with self.client.beta.messages.stream(
                model=self.model,
                max_tokens=max_tokens,
                system=system,
                messages=[{"role": "user", "content": prompt}],
                output_config={"effort": self.effort, "format": {"type": "json_schema", "schema": schema}},
                betas=["server-side-fallback-2026-07-01"],
                fallbacks="default",
            ) as stream:
                msg = stream.get_final_message()
        except anthropic.RateLimitError as e:
            raise LLMTransientError("Claude rate limit", code="rate_limited") from e
        except anthropic.APIConnectionError as e:
            raise LLMTransientError("Could not reach Claude", code="network") from e
        except anthropic.InternalServerError as e:
            raise LLMTransientError("Claude server error", code="provider_5xx") from e
        except anthropic.BadRequestError as e:
            raise LLMError(f"Claude rejected the request: {e.message}", code="bad_request") from e
        except anthropic.APIStatusError as e:
            if e.status_code >= 500 or e.status_code == 429:
                raise LLMTransientError(f"Claude error {e.status_code}", code="provider_error") from e
            raise LLMError(f"Claude error {e.status_code}", code="provider_error") from e

        if msg.stop_reason == "refusal":
            raise LLMRefusal("The model declined to process this conversation", code="refusal")
        if msg.stop_reason == "max_tokens":
            raise LLMInvalidOutput("Output was truncated (max_tokens)", code="truncated")
        text = "".join(b.text for b in msg.content if getattr(b, "type", None) == "text")
        if not text:
            raise LLMInvalidOutput("Empty model output", code="empty")
        return text
