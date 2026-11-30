"""Whisper transcription via OpenAI or any OpenAI-compatible host (e.g. Groq's free whisper-large-v3). Whisper has no diarisation, so every segment is `speaker_unknown`
(we do not guess who said what)."""
import io

import openai

from app.ai.stt.base import Segment, STTError, STTProvider, STTTransientError, TranscriptResult

MAX_BYTES = 25 * 1024 * 1024  # API limit per file


class OpenAIWhisperSTT(STTProvider):
    name = "openai"

    def __init__(self, api_key: str, model: str = "whisper-1", timeout: float = 600.0, base_url: str | None = None, provider_name: str = "openai"):
        self.client = openai.OpenAI(api_key=api_key, timeout=timeout, max_retries=2, base_url=base_url)
        self.model = model
        self.name = provider_name

    def transcribe(self, audio: bytes, content_type: str, language: str) -> TranscriptResult:
        if len(audio) > MAX_BYTES:
            raise STTError("Recording is larger than 25 MB, which Whisper can't accept. Use the Deepgram provider for long calls.", code="too_large_for_provider")
        ext = {"audio/mp4": "m4a", "audio/mpeg": "mp3", "audio/wav": "wav", "audio/ogg": "ogg", "audio/aac": "aac", "audio/3gpp": "3gp"}.get(content_type, "m4a")
        f = io.BytesIO(audio); f.name = f"call.{ext}"
        try:
            resp = self.client.audio.transcriptions.create(model=self.model, file=f, response_format="verbose_json",
                                                           timestamp_granularities=["segment"], language=language.split("-")[0])
        except openai.RateLimitError as e:
            raise STTTransientError("Transcription rate limited", code="rate_limited") from e
        except openai.APIConnectionError as e:
            raise STTTransientError("Could not reach the transcription service", code="network") from e
        except openai.APIStatusError as e:
            if e.status_code >= 500:
                raise STTTransientError(f"Transcription error {e.status_code}", code="provider_error") from e
            detail = str(getattr(e, "message", "") or e)[:200]
            raise STTError(f"Transcription rejected the audio ({e.status_code}): {detail}", code="stt_rejected") from e
        segs = [Segment(id=i, speaker="speaker_unknown", start=float(s.start), end=float(s.end), text=s.text.strip())
                for i, s in enumerate(getattr(resp, "segments", None) or []) if s.text.strip()]
        if not segs:
            raise STTError("No speech was detected in the recording", code="no_speech")
        return TranscriptResult(segments=segs, language=language, provider=self.name, diarized=False)
