import json
from types import SimpleNamespace

import anthropic
import httpx
import pytest

from app.ai.llm.anthropic_provider import AnthropicProvider
from app.ai.llm.base import LLMInvalidOutput, LLMRefusal, LLMTransientError, strict_json_schema
from app.ai.llm.scripted import ScriptedLLM
from app.ai.schemas import ExtractionOutput, NBAOutput, SummaryOutput
from app.ai.stt.base import STTError
from app.ai.stt.deepgram import DeepgramSTT


def test_strict_schema_closes_every_object_and_requires_all_fields():
    s = strict_json_schema(ExtractionOutput)
    def check(node):
        if isinstance(node, dict):
            if node.get("type") == "object" and "properties" in node:
                assert node["additionalProperties"] is False
                assert set(node["required"]) == set(node["properties"])
            assert "minimum" not in node and "maximum" not in node and "title" not in node
            for v in node.values():
                check(v)
        elif isinstance(node, list):
            for v in node:
                check(v)
    check(s)


def test_invalid_model_output_is_rejected():
    llm = ScriptedLLM()
    llm.queue("SummaryOutput", {"summary": "x", "discussion_points": [], "call_outcome": None, "sentiment": "ecstatic", "buying_intent": "high", "intent_rationale": None})
    with pytest.raises(LLMInvalidOutput):
        llm.generate_structured("s", "p", SummaryOutput)
    llm.queue("NBAOutput", "not json at all")
    with pytest.raises(LLMInvalidOutput):
        llm.generate_structured("s", "p", NBAOutput)


def test_confidence_out_of_range_is_rejected():
    llm = ScriptedLLM()
    llm.queue("NBAOutput", {"actions": [{"title": "t", "description": None, "reason": "r", "action_type": "call", "source_type": "ai_suggestion",
                                         "date_phrase_english": None, "expected_outcome": None, "confidence": 7, "evidence_segment_ids": []}]})
    with pytest.raises(LLMInvalidOutput):
        llm.generate_structured("s", "p", NBAOutput)


class _FakeStream:
    def __init__(self, msg):
        self.msg = msg
    def __enter__(self):
        return self
    def __exit__(self, *a):
        return False
    def get_final_message(self):
        return self.msg


def _provider(monkeypatch, msg=None, exc=None):
    p = AnthropicProvider(api_key="test-key-not-real", model="claude-opus-5-5")
    def stream(**kwargs):
        assert kwargs["output_config"]["format"]["type"] == "json_schema"
        assert kwargs["model"] == "claude-opus-5-5"
        if exc:
            raise exc
        return _FakeStream(msg)
    monkeypatch.setattr(p.client.beta.messages, "stream", stream)
    return p


SUMMARY = {"summary": "s", "discussion_points": [], "call_outcome": None, "sentiment": "neutral", "buying_intent": "unclear", "intent_rationale": None}


def test_anthropic_success(monkeypatch):
    msg = SimpleNamespace(stop_reason="end_turn", content=[SimpleNamespace(type="text", text=json.dumps(SUMMARY))])
    out = _provider(monkeypatch, msg).generate_structured("sys", "prompt", SummaryOutput)
    assert out.buying_intent == "unclear"


def test_anthropic_refusal_and_truncation(monkeypatch):
    with pytest.raises(LLMRefusal):
        _provider(monkeypatch, SimpleNamespace(stop_reason="refusal", content=[])).generate_structured("s", "p", SummaryOutput)
    with pytest.raises(LLMInvalidOutput):
        _provider(monkeypatch, SimpleNamespace(stop_reason="max_tokens", content=[SimpleNamespace(type="text", text="{")])).generate_structured("s", "p", SummaryOutput)


def test_anthropic_rate_limit_is_transient(monkeypatch):
    resp = httpx.Response(429, request=httpx.Request("POST", "https://api.anthropic.com/v1/messages"))
    err = anthropic.RateLimitError("slow down", response=resp, body=None)
    with pytest.raises(LLMTransientError):
        _provider(monkeypatch, exc=err).generate_structured("s", "p", SummaryOutput)


def test_deepgram_parsing_uses_neutral_speaker_labels():
    body = {"results": {"utterances": [
        {"start": 0.0, "end": 2.0, "transcript": "Hello", "speaker": 0},
        {"start": 2.1, "end": 4.0, "transcript": "Hi, about the quote", "speaker": 1},
        {"start": 4.1, "end": 4.2, "transcript": "  ", "speaker": 1}]}}
    t = DeepgramSTT.parse(body, "en-IN")
    assert [s.speaker for s in t.segments] == ["speaker_1", "speaker_2"] and t.diarized and t.segments[1].id == 1
    with pytest.raises(STTError):
        DeepgramSTT.parse({"results": {"utterances": []}}, "en-IN")


def test_fields_named_like_schema_keywords_survive():
    # Regression: ActionOut has a field called "title"; it must stay in the schema.
    s = strict_json_schema(NBAOutput)
    action = s["$defs"]["ActionOut"]
    assert "title" in action["properties"] and "title" in action["required"]
    assert set(action["required"]) == set(action["properties"])
