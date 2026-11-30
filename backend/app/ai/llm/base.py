"""Provider-neutral LLM interface. Business logic only ever sees validated Pydantic models."""
from abc import ABC, abstractmethod
from typing import TypeVar

from pydantic import BaseModel, ValidationError

T = TypeVar("T", bound=BaseModel)


class LLMError(Exception):
    """Base class. `retryable` tells the pipeline whether a retry might succeed."""

    retryable = False

    def __init__(self, message: str, code: str = "llm_error"):
        super().__init__(message)
        self.code = code


class LLMTransientError(LLMError):
    retryable = True


class LLMRefusal(LLMError):
    pass


class LLMInvalidOutput(LLMError):
    retryable = True  # a fresh sample often validates


class LLMProvider(ABC):
    name: str
    model: str

    @abstractmethod
    def _complete_json(self, system: str, prompt: str, schema: dict, schema_name: str, max_tokens: int) -> str:
        """Return the raw JSON text produced by the model (constrained to `schema` where supported)."""

    def generate_structured(self, system: str, prompt: str, output: type[T], max_tokens: int = 8000) -> T:
        raw = self._complete_json(system, prompt, strict_json_schema(output), output.__name__, max_tokens)
        try:
            return output.model_validate_json(raw)
        except ValidationError as e:
            # Never trust model output that doesn't validate.
            raise LLMInvalidOutput(f"{self.name} output failed validation for {output.__name__}: {e.error_count()} errors", code="invalid_output") from e


_UNSUPPORTED_KEYS = {"default", "title", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "minLength", "maxLength", "pattern", "format", "minItems", "maxItems", "examples"}


def strict_json_schema(model: type[BaseModel]) -> dict:
    """Pydantic JSON schema → strict structured-output schema: every object closed, every property required
    (optionality is expressed with null), and keywords structured-output engines reject removed."""
    schema = model.model_json_schema()

    def walk(node):
        if isinstance(node, dict):
            for k in list(node):
                if k in _UNSUPPORTED_KEYS:
                    node.pop(k)
            if node.get("type") == "object" and "properties" in node:
                node["additionalProperties"] = False
                node["required"] = list(node["properties"].keys())
                # Keys of "properties" are field NAMES (a field may be called "title" or "format"): never strip them.
                for field_schema in node["properties"].values():
                    walk(field_schema)
            for k, v in node.items():
                if k != "properties":
                    walk(v)
        elif isinstance(node, list):
            for v in node:
                walk(v)

    walk(schema)
    return schema
