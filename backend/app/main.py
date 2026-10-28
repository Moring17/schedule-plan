"""FastAPI 应用入口。"""

import logging
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone

from fastapi import Depends, FastAPI
from fastapi.middleware.cors import CORSMiddleware
from apscheduler.schedulers.asyncio import AsyncIOScheduler
from apscheduler.triggers.interval import IntervalTrigger
from sqlalchemy import text

from app.config import get_settings
from app.database import AsyncSessionLocal, engine
from app.ai.heartbeat import run_heartbeat
from app.ai.memory import backfill_embeddings
from app.routers import ai, focus, plans, stats, sync, tags, qq_admin
from app.services.focus_ingestion import FocusError
from app.services.focus_retention import FocusRawRetentionModule
from app.security import api_key_middleware
from app.services.backup import backup_if_due
from app.services.push import redeliver_pending

settings = get_settings()
logger = logging.getLogger(__name__)


def _cors_origins() -> list[str]:
    """CORS 允许来源：显式白名单；留空则不带凭证的通用放行。

    默认 `["*"]` 是为兼容局域网内旧客户端；建议显式配置
    `CORS_ALLOW_ORIGINS` 收敛到实际来源（风险清单 R-02）。
    """
    raw = settings.CORS_ALLOW_ORIGINS.strip()
    if not raw:
        return ["*"]
    return [item.strip() for item in raw.split(",") if item.strip()]



@asynccontextmanager
async def lifespan(_: FastAPI):
    scheduler: AsyncIOScheduler | None = None
    retention_scheduler: AsyncIOScheduler | None = None
    if settings.HEARTBEAT_SCHEDULER:
        scheduler = AsyncIOScheduler(timezone="Asia/Shanghai")

        async def heartbeat_tick() -> None:
            """每 90 秒检查一次心跳条件；满足则产夜记 + 推送，并补发未投递通知。"""
            async with AsyncSessionLocal() as db:
                try:
                    result = await run_heartbeat(db)
                    if not result.get("ok"):
                        reason = result.get("reason", "")
                        # 常规未到窗口不必记日志，其余原因（开关/配额/失败）值得记录
                        if "不在心跳时间窗" not in reason:
                            logger.info("心跳检查：%s", reason or result)
                    await redeliver_pending(db)
                except Exception:
                    logger.exception("心跳调度任务异常")

        scheduler.add_job(
            heartbeat_tick,
            IntervalTrigger(seconds=settings.HEARTBEAT_INTERVAL_SECONDS),
            id="heartbeat",
            max_instances=1,
            coalesce=True,
            misfire_grace_time=30,
        )

        async def backup_tick() -> None:
            """冷备份到期检查（距上次 ≥ AI_BACKUP_HOURS 才写快照；未配置 TF 卡目录则静默跳过）。"""
            async with AsyncSessionLocal() as db:
                try:
                    result = await backup_if_due(db)
                    if result.get("ok") is False and "未到期" not in result.get("reason", "") \
                            and "未配置" not in result.get("reason", ""):
                        logger.info("记忆库备份：%s", result.get("reason") or result)
                except Exception:
                    logger.exception("记忆库备份任务异常")

        # 启动即检查一次（PC 每天开机，开机后尽快补上当天的快照），此后每 6 小时复查
        scheduler.add_job(backup_tick, id="backup-startup", max_instances=1)
        scheduler.add_job(
            backup_tick,
            IntervalTrigger(hours=6),
            id="backup-periodic",
            max_instances=1,
            coalesce=True,
            misfire_grace_time=600,
        )

        async def embed_backfill() -> None:
            """启动回填：给未向量化的记忆补 embedding（首次会下载模型，线程池不阻塞）。"""
            async with AsyncSessionLocal() as db:
                try:
                    n = await backfill_embeddings(db)
                    if n:
                        logger.info("记忆向量回填完成：%s 条", n)
                except Exception:
                    logger.exception("记忆向量回填异常")

        scheduler.add_job(embed_backfill, id="embed-backfill", max_instances=1)

        scheduler.start()
        logger.info("心跳调度器已启动（每 %s 秒检查）", settings.HEARTBEAT_INTERVAL_SECONDS)
    if settings.FOCUS_RAW_RETENTION_SCHEDULER:
        retention_scheduler = AsyncIOScheduler(timezone="UTC")

        async def focus_retention_tick() -> None:
            async with AsyncSessionLocal() as db:
                try:
                    await FocusRawRetentionModule(db).purge_expired(
                        datetime.now(timezone.utc) - timedelta(days=settings.FOCUS_RAW_RETENTION_DAYS),
                        settings.FOCUS_RAW_RETENTION_BATCH_SIZE,
                    )
                except Exception:
                    # Exception text can contain parameters; log only a safe code.
                    logger.error("focus retention: RETENTION_FAILED")

        retention_scheduler.add_job(
            focus_retention_tick, IntervalTrigger(hours=24), id="focus-raw-retention",
            max_instances=1, coalesce=True, misfire_grace_time=600,
        )
        retention_scheduler.start()
    yield
    if scheduler is not None:
        scheduler.shutdown(wait=False)
    if retention_scheduler is not None:
        retention_scheduler.shutdown(wait=False)
    await engine.dispose()


app = FastAPI(
    title=settings.APP_NAME,
    version=settings.APP_VERSION,
    description="Schedule Plan 计划管理 App 后端服务",
    lifespan=lifespan,
)

# 共享密钥护栏走中间件而非全局 dependencies，因为后者无法按路径豁免：
# 健康检查必须保持无鉴权（App 端看门狗需在密钥缺失/错误时仍能探测服务存活），
# 文档页也需在浏览器中可直接打开。见 app/security.py。
app.middleware("http")(api_key_middleware)

app.add_middleware(
    CORSMiddleware,
    allow_origins=_cors_origins(),
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(plans.router)
app.include_router(tags.router)
app.include_router(stats.router)
app.include_router(sync.router)
app.include_router(ai.router)
app.include_router(focus.router)
app.include_router(qq_admin.router)
app.add_exception_handler(FocusError, focus.focus_error_handler)


@app.get("/health")
async def health() -> dict:
    """健康检查：含数据库连通性（app 端看门狗依赖此接口）。"""
    db_ok = True
    try:
        async with AsyncSessionLocal() as session:
            await session.execute(text("SELECT 1"))
    except Exception:
        logger.exception("健康检查：数据库不可用")
        db_ok = False
    return {"status": "ok" if db_ok else "degraded", "db": db_ok}
