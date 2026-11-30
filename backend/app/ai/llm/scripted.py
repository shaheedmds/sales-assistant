"""Deterministic provider for tests and offline development ONLY (refused in production by Settings).

It returns pre-registered JSON per output schema, so pipeline tests exercise validation, grounding,
date resolution, dedupe and persistence without network access. It is not an AI and is never
presented to users as one.
"""
import json
from collections import defaultdict, deque

from app.ai.llm.base import LLMError, LLMProvider


class ScriptedLLM(LLMProvider):
    name = "scripted"

    def __init__(self) -> None:
        self.model = "scripted"
        self.responses: dict[str, deque] = defaultdict(deque)
        self.calls: list[tuple[str, str]] = []

    def queue(self, schema_name: str, payload: dict | str | Exception) -> None:
        self.responses[schema_name].append(payload)

    def _complete_json(self, system: str, prompt: str, schema: dict, schema_name: str, max_tokens: int) -> str:
        self.calls.append((schema_name, prompt))
        if not self.responses[schema_name]:
            raise LLMError(f"No scripted response for {schema_name}", code="not_scripted")
        item = self.responses[schema_name].popleft()
        if isinstance(item, Exception):
            raise item
        return item if isinstance(item, str) else json.dumps(item)
