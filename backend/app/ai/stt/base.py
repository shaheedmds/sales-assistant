from abc import ABC, abstractmethod

from pydantic import BaseModel


class Segment(BaseModel):
    id: int
    speaker: str  # neutral labels only: speaker_1, speaker_2 … or speaker_unknown
    start: float
    end: float
    text: str


class TranscriptResult(BaseModel):
    segments: list[Segment]
    language: str | None
    provider: str
    diarized: bool

    @property
    def full_text(self) -> str:
        return "\n".join(s.text for s in self.segments)


class STTError(Exception):
    retryable = False

    def __init__(self, message: str, code: str = "stt_error"):
        super().__init__(message)
        self.code = code


class STTTransientError(STTError):
    retryable = True


class STTProvider(ABC):
    name: str

    @abstractmethod
    def transcribe(self, audio: bytes, content_type: str, language: str) -> TranscriptResult: ...
