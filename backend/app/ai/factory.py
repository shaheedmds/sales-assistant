from app.ai.llm.base import LLMProvider
from app.ai.stt.base import STTProvider
from app.core.config import get_settings

_llm: LLMProvider | None = None
_stt: STTProvider | None = None


class ProviderConfigError(Exception):
    pass


def get_llm() -> LLMProvider:
    global _llm
    if _llm is None:
        s = get_settings()
        if s.llm_provider == "anthropic":
            if not s.anthropic_api_key:
                raise ProviderConfigError("ANTHROPIC_API_KEY is not configured")
            from app.ai.llm.anthropic_provider import AnthropicProvider
            _llm = AnthropicProvider(s.anthropic_api_key.get_secret_value(), s.anthropic_model, s.llm_timeout_seconds)
        elif s.llm_provider == "openai":
            if not s.openai_api_key:
                raise ProviderConfigError("OPENAI_API_KEY is not configured")
            from app.ai.llm.openai_provider import OpenAIProvider
            _llm = OpenAIProvider(s.openai_api_key.get_secret_value(), s.openai_model or "", s.llm_timeout_seconds)
        elif s.llm_provider == "groq":
            if not s.groq_api_key:
                raise ProviderConfigError("GROQ_API_KEY is not configured")
            from app.ai.llm.groq_provider import GroqProvider
            _llm = GroqProvider(s.groq_api_key.get_secret_value(), s.groq_model, s.llm_timeout_seconds)
        else:
            from app.ai.llm.scripted import ScriptedLLM
            _llm = ScriptedLLM()
    return _llm


def get_stt() -> STTProvider:
    global _stt
    if _stt is None:
        s = get_settings()
        if s.stt_provider == "deepgram":
            if not s.deepgram_api_key:
                raise ProviderConfigError("DEEPGRAM_API_KEY is not configured")
            from app.ai.stt.deepgram import DeepgramSTT
            _stt = DeepgramSTT(s.deepgram_api_key.get_secret_value(), s.deepgram_model)
        elif s.stt_provider == "openai":
            if not s.openai_api_key:
                raise ProviderConfigError("OPENAI_API_KEY is not configured")
            from app.ai.stt.openai_whisper import OpenAIWhisperSTT
            _stt = OpenAIWhisperSTT(s.openai_api_key.get_secret_value(), s.openai_stt_model)
        elif s.stt_provider == "groq":
            if not s.groq_api_key:
                raise ProviderConfigError("GROQ_API_KEY is not configured")
            from app.ai.llm.groq_provider import GROQ_BASE_URL
            from app.ai.stt.openai_whisper import OpenAIWhisperSTT
            _stt = OpenAIWhisperSTT(s.groq_api_key.get_secret_value(), s.groq_stt_model, base_url=GROQ_BASE_URL, provider_name="groq")
        else:
            from app.ai.stt.scripted import ScriptedSTT
            _stt = ScriptedSTT()
    return _stt


def set_providers(llm: LLMProvider | None = None, stt: STTProvider | None = None) -> None:
    global _llm, _stt
    _llm, _stt = llm, stt
