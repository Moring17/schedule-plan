"""模型供应商配置的纯单元测试，不依赖数据库或真实 API。"""

from app.ai.llm import LLMClient
from app.config import Settings, get_settings


def test_provider_defaults_and_separate_credentials() -> None:
    settings = Settings(
        _env_file=None,
        AI_PROVIDER="deepseek",
        AI_API_KEY="legacy-deepseek",
        AI_GLM_API_KEY="glm-secret",
        AI_GPT_API_KEY="gpt-secret",
        AI_GPT_MODEL="gpt-custom",
    )

    deepseek = settings.ai_provider_config("deepseek")
    glm = settings.ai_provider_config("glm")
    gpt = settings.ai_provider_config("gpt")

    assert deepseek.api_key == "legacy-deepseek"
    assert glm.base_url == "https://open.bigmodel.cn/api/paas/v4"
    assert glm.model == "glm-5.2"
    assert glm.api_key == "glm-secret"
    assert gpt.base_url == "https://api.openai.com/v1"
    assert gpt.model == "gpt-custom"
    assert gpt.api_key == "gpt-secret"


def test_unknown_provider_falls_back_to_deepseek() -> None:
    settings = Settings(_env_file=None, AI_PROVIDER="unknown", AI_API_KEY="")
    assert settings.ai_provider_config("other").provider == "deepseek"


def test_llm_client_uses_selected_provider(monkeypatch) -> None:
    settings = Settings(
        _env_file=None,
        AI_PROVIDER="deepseek",
        AI_GLM_API_KEY="glm-secret",
        AI_GLM_MODEL="glm-test",
    )
    monkeypatch.setattr("app.ai.llm.get_settings", lambda: settings)
    client = LLMClient("glm")
    assert client.provider == "glm"
    assert client.model == "glm-test"
    assert client.base_url == "https://open.bigmodel.cn/api/paas/v4"
