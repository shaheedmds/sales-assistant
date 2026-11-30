"""Deepgram pre-recorded transcription with diarisation (supports en-IN and long files)."""
import httpx

from app.ai.stt.base import Segment, STTError, STTProvider, STTTransientError, TranscriptResult


class DeepgramSTT(STTProvider):
    name = "deepgram"
    URL = "https://api.deepgram.com/v1/listen"

    def __init__(self, api_key: str, model: str = "nova-2", timeout: float = 600.0):
        self.api_key = api_key
        self.model = model
        self.timeout = timeout

    def transcribe(self, audio: bytes, content_type: str, language: str) -> TranscriptResult:
        params = {"model": self.model, "language": language, "diarize": "true", "punctuate": "true", "smart_format": "true", "utterances": "true"}
        try:
            r = httpx.post(self.URL, params=params, content=audio, headers={"Authorization": f"Token {self.api_key}", "Content-Type": content_type}, timeout=self.timeout)
        except httpx.TransportError as e:
            raise STTTransientError("Could not reach the speech-to-text service", code="network") from e
        if r.status_code == 429 or r.status_code >= 500:
            raise STTTransientError(f"Speech-to-text service error {r.status_code}", code="provider_error")
        if r.status_code >= 400:
            raise STTError(f"Speech-to-text rejected the audio ({r.status_code})", code="stt_rejected")
        return self.parse(r.json(), language)

    @staticmethod
    def parse(body: dict, language: str) -> TranscriptResult:
        utterances = (body.get("results") or {}).get("utterances") or []
        segments: list[Segment] = []
        for u in utterances:
            text = (u.get("transcript") or "").strip()
            if not text:
                continue
            spk = u.get("speaker")
            segments.append(Segment(id=len(segments), speaker=f"speaker_{int(spk) + 1}" if spk is not None else "speaker_unknown",
                                    start=float(u.get("start", 0)), end=float(u.get("end", 0)), text=text))
        if not segments:
            raise STTError("No speech was detected in the recording", code="no_speech")
        return TranscriptResult(segments=segments, language=language, provider="deepgram", diarized=any(s.speaker != "speaker_unknown" for s in segments))
