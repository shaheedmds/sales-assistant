"""Normalises any accepted recording (m4a/3gp/amr/aac/wav/ogg/mp3) to 16 kHz mono MP3 before
speech-to-text. Phone recorders use containers/codecs (3GP, AMR-NB) that STT APIs may reject, and
Whisper resamples to 16 kHz anyway. Uses the static ffmpeg bundled with imageio-ffmpeg.

Input goes through a temporary FILE, never stdin: phone MP4/3GP recordings store their index
("moov" atom) at the end, which ffmpeg can't reach on a non-seekable pipe — it then emits an
empty MP3 with exit code 0. The output duration is checked against the input for the same reason.
"""
import io
import os
import subprocess
import tempfile

from app.ai.stt.base import STTError


def to_mp3_16k(data: bytes, expected_ms: int | None = None, timeout_s: int = 300) -> bytes:
    import imageio_ffmpeg
    import mutagen

    with tempfile.TemporaryDirectory() as d:
        src, dst = os.path.join(d, "in"), os.path.join(d, "out.mp3")
        with open(src, "wb") as f:
            f.write(data)
        cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-hide_banner", "-loglevel", "error", "-y", "-i", src,
               "-vn", "-ac", "1", "-ar", "16000", "-c:a", "libmp3lame", "-b:a", "32k", dst]
        try:
            r = subprocess.run(cmd, capture_output=True, timeout=timeout_s)
        except subprocess.TimeoutExpired as e:
            raise STTError("Converting the recording took too long", code="transcode_timeout") from e
        out = open(dst, "rb").read() if os.path.exists(dst) else b""
    err = r.stderr.decode(errors="ignore").strip()[:200]  # ffmpeg's codec/container diagnostics only
    try:
        got_ms = int(mutagen.File(io.BytesIO(out)).info.length * 1000) if out else 0
    except Exception:
        got_ms = 0
    if r.returncode != 0 or got_ms < 500 or (expected_ms and got_ms < 0.8 * expected_ms):
        raise STTError(f"The recording's audio couldn't be converted ({got_ms} ms of {expected_ms or '?'} ms). {err}".strip(), code="undecodable_audio")
    return out
