"""Audio validation: identify the real container by magic bytes (not the extension) and read duration."""
import io
from dataclasses import dataclass

SUPPORTED_FORMATS = {"m4a", "mp3", "wav", "aac", "amr", "ogg", "opus", "3gp"}

CONTENT_TYPES = {
    "m4a": "audio/mp4", "3gp": "audio/3gpp", "mp3": "audio/mpeg", "wav": "audio/wav",
    "aac": "audio/aac", "amr": "audio/amr", "ogg": "audio/ogg", "opus": "audio/ogg",
}


class AudioValidationError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


@dataclass
class AudioInfo:
    format: str
    duration_ms: int | None
    content_type: str


def sniff_format(head: bytes) -> str | None:
    if len(head) < 12:
        return None
    if head[4:8] == b"ftyp":
        brand = head[8:12]
        return "3gp" if brand.startswith(b"3g") else "m4a"
    if head.startswith(b"ID3") or (head[0] == 0xFF and (head[1] & 0xE0) == 0xE0 and (head[1] & 0x06) != 0):
        return "mp3"
    if head[0] == 0xFF and (head[1] & 0xF6) == 0xF0:  # ADTS AAC sync word, layer 00
        return "aac"
    if head.startswith(b"RIFF") and head[8:12] == b"WAVE":
        return "wav"
    if head.startswith(b"#!AMR"):
        return "amr"
    if head.startswith(b"OggS"):
        return "opus" if b"OpusHead" in head[:64] else "ogg"
    return None


def _amr_duration_ms(data: bytes) -> int | None:
    # AMR-NB storage format: "#!AMR\n" then 20 ms frames whose size depends on the mode in the header byte.
    sizes = [12, 13, 15, 17, 19, 20, 26, 31, 5, 0, 0, 0, 0, 0, 0, 0]
    if data.startswith(b"#!AMR-WB\n"):
        sizes = [17, 23, 32, 36, 40, 46, 50, 58, 60, 5, 0, 0, 0, 0, 0, 0]
        pos = 9
    elif data.startswith(b"#!AMR\n"):
        pos = 6
    else:
        return None
    frames = 0
    while pos < len(data):
        mode = (data[pos] >> 3) & 0x0F
        pos += 1 + sizes[mode]
        frames += 1
    return frames * 20


def inspect_audio(data: bytes) -> AudioInfo:
    if not data:
        raise AudioValidationError("empty_file", "The file is empty")
    fmt = sniff_format(data[:64])
    if fmt is None:
        raise AudioValidationError("unsupported_format", "The file is not a supported audio format (mp3, m4a, aac, wav, amr, ogg)")
    duration_ms: int | None = None
    if fmt == "amr":
        duration_ms = _amr_duration_ms(data)
    else:
        try:
            import mutagen

            if fmt == "aac":  # raw ADTS isn't auto-detected by mutagen.File
                from mutagen.aac import AAC
                f = AAC(io.BytesIO(data))
            else:
                f = mutagen.File(io.BytesIO(data))
            if f is not None and getattr(f, "info", None) is not None and getattr(f.info, "length", None):
                duration_ms = int(f.info.length * 1000)
        except Exception:
            duration_ms = None
    if duration_ms is not None and duration_ms <= 0:
        raise AudioValidationError("empty_audio", "The recording contains no audio")
    return AudioInfo(fmt, duration_ms, CONTENT_TYPES[fmt])
