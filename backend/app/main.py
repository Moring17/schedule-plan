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
from app.routers import ai, plans, stats, sync, tags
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
