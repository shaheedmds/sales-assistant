import logging

import pytest

from app.core.logging import RedactingFilter, redact
from app.services.audio import AudioValidationError, _amr_duration_ms, inspect_audio, sniff_format
from tests.conftest import wav_bytes


def test_sniffing():
    assert sniff_format(b"\x00\x00\x00\x20ftypM4A \x00\x00") == "m4a"
    assert sniff_format(b"\x00\x00\x00\x20ftyp3gp4\x00\x00") == "3gp"
    assert sniff_format(b"ID3\x04\x00\x00\x00\x00\x00\x00\x00\x00") == "mp3"
    assert sniff_format(b"\xff\xfb\x90\x00" + b"\x00" * 8) == "mp3"
    assert sniff_format(b"\xff\xf1\x50\x80" + b"\x00" * 8) == "aac"
    assert sniff_format(b"RIFF\x00\x00\x00\x00WAVEfmt ") == "wav"
    assert sniff_format(b"#!AMR\n" + b"\x00" * 10) == "amr"
    assert sniff_format(b"OggS" + b"\x00" * 30 + b"OpusHead" + b"\x00" * 30) == "opus"
    assert sniff_format(b"%PDF-1.7 trailer....") is None


def test_wav_duration():
    info = inspect_audio(wav_bytes(3.0))
    assert info.format == "wav" and 2900 <= info.duration_ms <= 3100


def test_amr_duration_estimate():
    frame = bytes([0x3C]) + b"\x00" * 31  # mode 7 (12.2 kbps) = 32 bytes per 20 ms frame
    assert _amr_duration_ms(b"#!AMR\n" + frame * 250) == 5000


def test_rejects_non_audio_and_empty():
    with pytest.raises(AudioValidationError) as e:
        inspect_audio(b"%PDF-1.7 not audio at all, definitely")
    assert e.value.code == "unsupported_format"
    with pytest.raises(AudioValidationError):
        inspect_audio(b"")


def test_log_redaction():
    s = redact("user priya@example.com called +91 98450 12345 with Bearer abc.def-ghi and key sk-ant-abcdefghijk")
    assert "priya@" not in s and "98450" not in s and "abc.def" not in s and "sk-ant-abc" not in s
    rec = logging.LogRecord("x", logging.INFO, "f", 1, "token %s", ("Bearer secret123",), None)
    RedactingFilter().filter(rec)
    assert "secret123" not in rec.getMessage()


def test_hosted_database_urls_and_any_secret_as_storage_key():
    from cryptography.fernet import Fernet

    from app.core.config import Settings
    from app.integrations.storage import fernet_key
    assert Settings(database_url="postgres://u:p@ep-x.neon.tech/db?sslmode=require").database_url.startswith("postgresql+psycopg://u:p@ep-x.neon.tech")
    Fernet(fernet_key(b"render-generated-random-value=="))      # derived key is valid
    k = Fernet.generate_key()
    assert fernet_key(k) == k                                   # real Fernet keys are used as-is


def test_transcode_normalises_phone_formats_to_16k_mono_mp3():
    import io

    import mutagen

    from app.services.transcode import to_mp3_16k
    from tests.conftest import wav_bytes
    out = to_mp3_16k(wav_bytes(2.0, rate=8000))
    info = mutagen.File(io.BytesIO(out)).info
    assert info.sample_rate == 16000 and info.channels == 1 and 1.8 < info.length < 2.3


def test_transcode_reports_undecodable_audio():
    import pytest

    from app.ai.stt.base import STTError
    from app.services.transcode import to_mp3_16k
    with pytest.raises(STTError) as e:
        to_mp3_16k(b"\x00\x00\x00\x20ftypM4A " + b"garbage" * 50)
    assert e.value.code == "undecodable_audio"


def test_transcode_handles_phone_mp4_with_index_at_end(tmp_path):
    """Regression: 3GP/MP4 with the moov atom at the end produced an EMPTY mp3 when piped via stdin."""
    import io
    import subprocess

    import imageio_ffmpeg
    import mutagen

    from app.services.transcode import to_mp3_16k
    from tests.conftest import wav_bytes
    src = tmp_path / "in.wav"; src.write_bytes(wav_bytes(4.0, rate=8000))
    out = tmp_path / "phone.m4a"   # default mp4 muxing writes moov at the end, like phone recorders
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-loglevel", "error", "-i", str(src), "-c:a", "aac", "-f", "3gp", str(out)], check=True)
    mp3 = to_mp3_16k(out.read_bytes(), expected_ms=4000)
    assert 3.8 < mutagen.File(io.BytesIO(mp3)).info.length < 4.3
