"""后端模型供应商选择：数据库只保存当前选择，密钥留在服务器环境变量。"""

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import AiProviderConfig, get_settings
from app.models.ai import AiSetting

_PROVIDER_KEY = "provider_override"
_SUPPORTED = {"deepseek", "glm", "gpt"}


async def get_active_provider(db: AsyncSession) -> str:
    row = (
        await db.execute(select(AiSetting).where(AiSetting.key == _PROVIDER_KEY))
    ).scalar_one_or_none()
    candidate = (row.value if row is not None else get_settings().AI_PROVIDER).strip().lower()
    return candidate if candidate in _SUPPORTED else "deepseek"


async def get_active_provider_config(db: AsyncSession) -> AiProviderConfig:
    return get_settings().ai_provider_config(await get_active_provider(db))


def provider_status(active: str) -> dict:
    settings = get_settings()
    configs = settings.configured_ai_providers()
    current = settings.ai_provider_config(active)
    return {
        "provider": current.provider,
        "model": current.model,
        "configured": current.configured,
        "providers": [
            {
                "provider": item.provider,
                "model": item.model,
                "base_url": item.base_url,
                "configured": item.configured,
            }
            for item in configs
        ],
    }
