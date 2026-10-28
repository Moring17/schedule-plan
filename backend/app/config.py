"""应用配置：从环境变量或 .env 文件读取。"""

from dataclasses import dataclass
from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict
from pydantic import Field


# Android 直连默认值由 backend/tests/test_ai_provider_contract.py 做跨端一致性守护。
AI_PROVIDER_DEFAULTS: dict[str, tuple[str, str]] = {
    "deepseek": ("https://api.deepseek.com", "deepseek-v4-flash"),
    "glm": ("https://open.bigmodel.cn/api/paas/v4", "glm-5.2"),
    "gpt": ("https://api.openai.com/v1", "gpt-5"),
}


@dataclass(frozen=True)
class AiProviderConfig:
    """一个已解析的 OpenAI 兼容模型供应商配置。"""

    provider: str
    base_url: str
    api_key: str
    model: str

    @property
    def configured(self) -> bool:
        return bool(self.api_key.strip() and self.model.strip())


class Settings(BaseSettings):
    """集中管理后端运行所需的全部配置项。"""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    APP_NAME: str = "Schedule Plan API"
    APP_VERSION: str = "0.1.0"
    DEBUG: bool = True

    MYSQL_HOST: str = "127.0.0.1"
    MYSQL_PORT: int = 3306
    MYSQL_USER: str = "root"
    MYSQL_PASSWORD: str = ""
    MYSQL_DATABASE: str = "schedule_plan"

    # Focus raw data remains opt-in until production encryption is verified.
    FOCUS_RAW_PHYSIOLOGY_ENABLED: bool = False
    FOCUS_RAW_RETENTION_DAYS: int = Field(default=30, ge=1, le=365)
    FOCUS_RAW_RETENTION_BATCH_SIZE: int = Field(default=5000, ge=1, le=10000)
    FOCUS_RAW_RETENTION_SCHEDULER: bool = False
    # Enable only after focus migrations and shared-key authentication are ready.
    FOCUS_MCP_ENABLED: bool = False
    FOCUS_LONGITUDINAL_ENABLED: bool = False
    FOCUS_MCP_TIMEOUT_SECONDS: float = Field(default=8.0, ge=0.1, le=30.0)

    # AI 伴侣（OpenAI 兼容，DeepSeek / GPT 可切换）
    AI_PROVIDER: str = "deepseek"
    AI_BASE_URL: str = AI_PROVIDER_DEFAULTS["deepseek"][0]
    AI_API_KEY: str = ""
    AI_MODEL: str = AI_PROVIDER_DEFAULTS["deepseek"][1]
    AI_TEMPERATURE: float = 0.7
    AI_MAX_TOOL_ROUNDS: int = 8
    AI_CONTEXT_TOKEN_BUDGET: int = 16000
    # 思考强度：low 实际降档（v4-flash 的 medium/high/xhigh 都映射为 high），
    # disabled 整体关闭，空串走 API 默认（enabled + high，最贵）。
    # 思维链按输出价计费，是单条对话成本的大头。
    AI_REASONING_EFFORT: str = "low"

    # 分供应商配置。空值会回退到旧版 AI_*（当前供应商）或内置默认值。
    AI_DEEPSEEK_BASE_URL: str = ""
    AI_DEEPSEEK_API_KEY: str = ""
    AI_DEEPSEEK_MODEL: str = ""
    AI_GLM_BASE_URL: str = ""
    AI_GLM_API_KEY: str = ""
    AI_GLM_MODEL: str = ""
    AI_GPT_BASE_URL: str = ""
    AI_GPT_API_KEY: str = ""
    AI_GPT_MODEL: str = ""

    # 访问护栏（风险清单 R-02/R-04）
    # 共享密钥：为空 = 不启用鉴权（兼容未升级客户端）；配置后缺失/错误一律拒绝
    API_SHARED_KEY: str = ""
    # Optional QQ administration bridge. QQ bearer is provisioned server-side only.
    QQ_ADMIN_ENABLED: bool = False
    QQ_ADMIN_TOKEN_FILE: str = ""
    # CORS 允许来源：逗号分隔；为空 = 通用放行（兼容现状）。建议收敛为实际来源
    CORS_ALLOW_ORIGINS: str = ""
    # 速率限制（每客户端 IP 每分钟次数）：0 表示不限
    RATE_LIMIT_CHAT_PER_MINUTE: int = 30
    RATE_LIMIT_PUSH_PER_MINUTE: int = 20

    # 服务器主动推送（ntfy 起步，后续小米推送 / FCM）
    PUSH_PROVIDER: str = "none"  # none | ntfy | mipush | fcm
    NTFY_BASE_URL: str = "https://ntfy.sh"
    NTFY_TOPIC: str = ""

    # 记忆库冷备份（TF 卡 / 任意目录；空 = 不备份，只落库）
    AI_BACKUP_DIR: str = ""  # 例：E:\mem_backup
    AI_BACKUP_KEEP: int = 60  # 保留最近多少份快照
    AI_BACKUP_HOURS: int = 24  # 距上次备份超过多少小时才再备（启动/定时检查）

    # 本地向量检索（fastembed + BGE，模型本机跑，记忆不出外网）
    AI_EMBED_MODEL: str = "BAAI/bge-small-zh-v1.5"
    AI_MEMORY_DEDUP_COSINE: float = 0.88  # 语义查重阈值：≥ 视为同一件事不重插

    # 心跳调度
    HEARTBEAT_SCHEDULER: bool = True  # 测试环境置 false 禁用调度器
    HEARTBEAT_INTERVAL_SECONDS: int = 90
    HEARTBEAT_MAX_PER_NIGHT: int = 2
    HEARTBEAT_MIN_INTERVAL_MINUTES: int = 190
    HEARTBEAT_IDLE_MINUTES: int = 40

    def ai_provider_config(self, provider: str | None = None) -> AiProviderConfig:
        """解析供应商；兼容旧版单供应商 AI_* 配置。"""
        selected = (provider or self.AI_PROVIDER).strip().lower()
        if selected not in {"deepseek", "glm", "gpt"}:
            selected = "deepseek"
        prefix = {"deepseek": "AI_DEEPSEEK", "glm": "AI_GLM", "gpt": "AI_GPT"}[selected]
        own_base = str(getattr(self, f"{prefix}_BASE_URL")).strip()
        own_key = str(getattr(self, f"{prefix}_API_KEY")).strip()
        own_model = str(getattr(self, f"{prefix}_MODEL")).strip()
        legacy_active = selected == self.AI_PROVIDER.strip().lower()
        default_base, default_model = AI_PROVIDER_DEFAULTS[selected]
        return AiProviderConfig(
            provider=selected,
            base_url=(own_base or (self.AI_BASE_URL.strip() if legacy_active else "") or default_base).rstrip("/"),
            api_key=own_key or (self.AI_API_KEY.strip() if legacy_active else ""),
            model=own_model or (self.AI_MODEL.strip() if legacy_active else "") or default_model,
        )

    def configured_ai_providers(self) -> list[AiProviderConfig]:
        return [self.ai_provider_config(name) for name in ("deepseek", "glm", "gpt")]

    @property
    def database_url(self) -> str:
        """构造 SQLAlchemy 异步连接串（aiomysql 驱动）。"""
        return (
            f"mysql+aiomysql://{self.MYSQL_USER}:{self.MYSQL_PASSWORD}"
            f"@{self.MYSQL_HOST}:{self.MYSQL_PORT}/{self.MYSQL_DATABASE}"
            "?charset=utf8mb4"
        )


@lru_cache
def get_settings() -> Settings:
    return Settings()
