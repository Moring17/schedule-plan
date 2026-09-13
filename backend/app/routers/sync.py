"""Retired legacy full-replacement sync endpoint."""

from fastapi import APIRouter, HTTPException

router = APIRouter(prefix="/api/v1/sync", tags=["sync"])


@router.post("")
async def sync_data() -> None:
    """Keep the old route visible while preventing destructive replacement."""
    raise HTTPException(status_code=410, detail="全量同步接口已退役")
