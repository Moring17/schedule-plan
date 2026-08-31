"""应用配置：从环境变量或 .env 文件读取。"""

from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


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

    # AI 伴侣（OpenAI 兼容，DeepSeek / GPT 可切换）
    AI_PROVIDER: str = "deepseek"
    AI_BASE_URL: str = "https://api.deepseek.com"
    AI_API_KEY: str = ""
    AI_MODEL: str = "deepseek-v4-flash"
    AI_TEMPERATURE: float = 0.7
    AI_MAX_TOOL_ROUNDS: int = 8
    AI_CONTEXT_TOKEN_BUDGET: int = 16000
    # 思考强度：low 实际降档（v4-flash 的 medium/high/xhigh 都映射为 high），
    # disabled 整体关闭，空串走 API 默认（enabled + high，最贵）。
    # 思维链按输出价计费，是单条对话成本的大头。
    AI_REASONING_EFFORT: str = "low"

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
