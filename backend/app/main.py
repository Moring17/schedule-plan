"""FastAPI 应用入口。"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from apscheduler.schedulers.asyncio import AsyncIOScheduler
from apscheduler.triggers.interval import IntervalTrigger
from sqlalchemy import text

from app.config import get_settings
from app.database import AsyncSessionLocal, engine
from app.ai.heartbeat import run_heartbeat
from app.ai.memory import backfill_embeddings
from app.routers import ai, plans, stats, sync, tags
from app.services.backup import backup_if_due
from app.services.push import redeliver_pending

settings = get_settings()
logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(_: FastAPI):
    scheduler: AsyncIOScheduler | None = None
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
    yield
    if scheduler is not None:
        scheduler.shutdown(wait=False)
    await engine.dispose()


app = FastAPI(
    title=settings.APP_NAME,
    version=settings.APP_VERSION,
    description="Schedule Plan 计划管理 App 后端服务",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(plans.router)
app.include_router(tags.router)
app.include_router(stats.router)
app.include_router(sync.router)
app.include_router(ai.router)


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
