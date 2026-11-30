"""Test/offline-only STT returning a pre-registered transcript (refused in production)."""
from app.ai.stt.base import STTError, STTProvider, TranscriptResult


class ScriptedSTT(STTProvider):
    name = "scripted"

    def __init__(self) -> None:
        self.results: list[TranscriptResult | Exception] = []
        self.calls = 0

    def transcribe(self, audio: bytes, content_type: str, language: str) -> TranscriptResult:
        self.calls += 1
        if not self.results:
            raise STTError("No scripted transcript", code="not_scripted")
        r = self.results.pop(0)
        if isinstance(r, Exception):
            raise r
        return r
