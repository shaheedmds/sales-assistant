"""Normalises any accepted recording (m4a/3gp/amr/aac/wav/ogg/mp3) to 16 kHz mono MP3 before
speech-to-text. Phone recorders use containers/codecs (3GP, AMR-NB) that STT APIs reject, and
Whisper resamples to 16 kHz anyway, so this loses nothing and makes uploads smaller.
Uses the static ffmpeg bundled with imageio-ffmpeg (no system package needed)."""
import subprocess

from app.ai.stt.base import STTError


def to_mp3_16k(data: bytes, timeout_s: int = 300) -> bytes:
    import imageio_ffmpeg

    cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-hide_banner", "-loglevel", "error", "-i", "pipe:0",
           "-vn", "-ac", "1", "-ar", "16000", "-c:a", "libmp3lame", "-b:a", "32k", "-f", "mp3", "pipe:1"]
    try:
        r = subprocess.run(cmd, input=data, capture_output=True, timeout=timeout_s)
    except subprocess.TimeoutExpired as e:
        raise STTError("Converting the recording took too long", code="transcode_timeout") from e
    if r.returncode != 0 or not r.stdout:
        # stderr is ffmpeg's own diagnostic about the container/codec — no user content.
        raise STTError(f"The recording's audio couldn't be decoded: {r.stderr.decode(errors='ignore').strip()[:200]}", code="undecodable_audio")
    return r.stdout
