"""Bounded HTTP adapter for focus ingestion; never logs request bodies."""

import json
import re

from fastapi import APIRouter, Depends, Request
from pydantic import ValidationError
from starlette.responses import JSONResponse

from app.config import get_settings
from app.database import get_db
from app.schemas.common import success
from app.schemas.focus import (
    FocusSessionManifestV1, FocusChunkV1, FocusSuccess, canonical_uuid,
    CONTRACT_VERSION, RECORD_MODELS, JsonFloat,
)
from app.services.focus_ingestion import FocusIngestionModule, FocusError, OwnerContext
from app.schemas.focus_summary import FocusSummarySuccess
from app.services.focus_statistics import FocusStatisticsService
from app.schemas.focus_outcome import FocusPlanOutcomeV1, FocusPlanOutcomeSuccess
from app.services.focus_outcome import FocusPlanOutcomeService
from app.schemas.focus_report import FocusReportScope, FocusTagReportSuccess
from app.services.focus_longitudinal import FocusLongitudinalAnalysis
from app.schemas.focus_advice import FocusAdviceCreate, FocusAdviceDecision, FocusAdviceApplication
from app.services.focus_advice import FocusAdviceService

router = APIRouter(prefix="/api/v1/focus", tags=["focus"])
MAX_BODY_BYTES = 256 * 1024


def request_schema(model) -> dict:
    """Inline schemas document bounded manual parsing without unresolved refs."""
    schema = model.model_json_schema(by_alias=True)
    definitions = schema.pop("$defs", {})

    def resolve(value):
        if isinstance(value, list):
            return [resolve(item) for item in value]
        if not isinstance(value, dict):
            return value
        if "$ref" in value:
            return resolve(definitions[value["$ref"].rsplit("/", 1)[1]])
        return {key: resolve(item) for key, item in value.items()}

    schema = resolve(schema)
    if model is FocusChunkV1:
        schema["properties"]["records"]["items"] = {
            "oneOf": [request_schema(record) for record in RECORD_MODELS.values()]}
    return schema


def request_documentation(model) -> dict:
    return {"requestBody": {"required": True, "content": {
        "application/json": {"schema": request_schema(model)}}}}


def get_focus_owner(request: Request) -> OwnerContext:
    """Fail closed for new focus routes, even during legacy key-free rollout."""
    key = get_settings().API_SHARED_KEY.strip()
    if not key or request.headers.get("x-api-key") != key:
        raise FocusError("AUTH_REQUIRED", 401)
    return OwnerContext(1)


def get_ingestion(db=Depends(get_db)) -> FocusIngestionModule:
    return FocusIngestionModule(db, raw_enabled=get_settings().FOCUS_RAW_PHYSIOLOGY_ENABLED)


def get_statistics(db=Depends(get_db)) -> FocusStatisticsService:
    return FocusStatisticsService(db)


def reject_constant(_: str):
    raise ValueError("non-finite JSON value")


def unique_object(pairs: list[tuple]) -> dict:
    value = {}
    for key, item in pairs:
        if key in value:
            raise ValueError("duplicate JSON key")
        value[key] = item
    return value


async def read_value(request: Request, schema):
    size = request.headers.get("content-length")
    if size:
        try:
            if int(size) > MAX_BODY_BYTES:
                raise FocusError("PAYLOAD_TOO_LARGE", 413)
        except ValueError:
            raise FocusError("INVALID_FIELD") from None
    body = bytearray()
    async for part in request.stream():
        if len(body) + len(part) > MAX_BODY_BYTES:
            raise FocusError("PAYLOAD_TOO_LARGE", 413)
        body.extend(part)
    try:
        data = json.loads(body, parse_constant=reject_constant, parse_float=JsonFloat,
                          object_pairs_hook=unique_object)
        if not isinstance(data, dict):
            raise ValueError("object required")
        if "contractVersion" in data and data["contractVersion"] != CONTRACT_VERSION:
            raise FocusError("UNSUPPORTED_CONTRACT_VERSION", 426,
                             context={"supported": [CONTRACT_VERSION]})
        return schema.model_validate(data)
    except ValidationError as error:
        failures = error.errors(include_input=False, include_context=False)
        if any(item["type"] == "literal_error" for item in failures):
            raise FocusError("UNSUPPORTED_ENUM_VALUE") from None
        raise FocusError("INVALID_FIELD") from None
    except (ValueError, UnicodeError):
        # Pydantic errors contain input values: never forward them to response/log.
        raise FocusError("INVALID_FIELD") from None


def validate_path(client_id: str) -> None:
    try:
        canonical_uuid(client_id)
    except ValueError:
        raise FocusError("INVALID_FIELD") from None


@router.put("/sessions/{client_id}", response_model=FocusSuccess,
            openapi_extra=request_documentation(FocusSessionManifestV1))
async def put_manifest(client_id: str, request: Request,
                       owner=Depends(get_focus_owner), service=Depends(get_ingestion)):
    validate_path(client_id)
    manifest = await read_value(request, FocusSessionManifestV1)
    if manifest.client_session_id != client_id:
        raise FocusError("INVALID_FIELD")
    return success(await service.put_manifest(owner, manifest))


@router.put("/sessions/{client_id}/chunks/{data_type}/{chunk_index}", response_model=FocusSuccess,
            openapi_extra=request_documentation(FocusChunkV1))
async def put_chunk(client_id: str, data_type: str, chunk_index: str, request: Request,
                    owner=Depends(get_focus_owner), service=Depends(get_ingestion)):
    validate_path(client_id)
    chunk = await read_value(request, FocusChunkV1)
    if (chunk.client_session_id != client_id or chunk.data_type != data_type
            or str(chunk.chunk_index) != chunk_index):
        raise FocusError("INVALID_FIELD")
    return success(await service.put_chunk(owner, chunk))


@router.get("/sessions/{client_id}/sync-status", response_model=FocusSuccess)
async def sync_status(client_id: str, owner=Depends(get_focus_owner), service=Depends(get_ingestion)):
    validate_path(client_id)
    return success(await service.get_status(owner, client_id))


@router.get("/sessions/{server_session_id}/summary", response_model=FocusSummarySuccess,
            responses={401: {"description": "AUTH_REQUIRED"}, 404: {"description": "SESSION_NOT_FOUND"},
                       409: {"description": "SESSION_NOT_COMPLETE"}, 422: {"description": "INVALID_FIELD"},
                       503: {"description": "SERVER_UNAVAILABLE"}})
async def session_summary(server_session_id: str, owner=Depends(get_focus_owner), service=Depends(get_statistics)):
    """Read-only summary by server ID (not the UUID used by sync routes)."""
    if not re.fullmatch(r"[1-9][0-9]{0,18}", server_session_id):
        raise FocusError("INVALID_FIELD")
    return success(await service.get_focus_session_summary(owner, int(server_session_id)))


@router.put("/sessions/{client_id}/plan-outcome", response_model=FocusPlanOutcomeSuccess,
            openapi_extra=request_documentation(FocusPlanOutcomeV1))
async def put_plan_outcome(client_id: str, request: Request,
                           owner=Depends(get_focus_owner), db=Depends(get_db)):
    validate_path(client_id)
    value = await read_value(request, FocusPlanOutcomeV1)
    if value.client_session_id != client_id:
        raise FocusError("INVALID_FIELD")
    return success(await FocusPlanOutcomeService(db).put(owner, value))


@router.get("/sessions/{client_id}/plan-outcome", response_model=FocusPlanOutcomeSuccess)
async def get_plan_outcome(client_id: str, owner=Depends(get_focus_owner), db=Depends(get_db)):
    validate_path(client_id)
    return success(await FocusPlanOutcomeService(db).get(owner, client_id))


async def focus_error_handler(_: Request, error: FocusError):
    headers = {"WWW-Authenticate": "X-API-Key"} if error.status == 401 else None
    return JSONResponse(status_code=error.status, content={"detail": error.detail()}, headers=headers)


@router.get("/tag-report", response_model=FocusTagReportSuccess)
async def tag_report(request: Request, owner=Depends(get_focus_owner), db=Depends(get_db)):
    if not get_settings().FOCUS_LONGITUDINAL_ENABLED:
        raise FocusError("FEATURE_DISABLED", 503)
    query = request.query_params
    allowed = {"primary_tag_ids", "date_from", "date_to"}
    if set(query) != allowed or any(len(query.getlist(name)) != 1 for name in allowed):
        raise FocusError("INVALID_FIELD")
    ids = query["primary_tag_ids"]
    if len(ids) > 100 or not re.fullmatch(r"[1-9][0-9]{0,18}(,[1-9][0-9]{0,18}){0,4}", ids):
        raise FocusError("INVALID_FIELD")
    try:
        scope = FocusReportScope.model_validate({"primaryTagIds": [int(part) for part in ids.split(",")],
            "dateFrom": query["date_from"], "dateTo": query["date_to"]})
    except (ValidationError, ValueError):
        raise FocusError("INVALID_FIELD") from None
    return success(await FocusLongitudinalAnalysis(db).report(owner, scope))


def require_advice_enabled():
    if not get_settings().FOCUS_LONGITUDINAL_ENABLED:
        raise FocusError("FEATURE_DISABLED", 503)


def advice_path(value):
    if not re.fullmatch(r"[1-9][0-9]{0,18}", value) or int(value) >= 2**63:
        raise FocusError("INVALID_FIELD")
    return int(value)


@router.post("/advice", openapi_extra=request_documentation(FocusAdviceCreate))
async def create_advice(request: Request, owner=Depends(get_focus_owner), db=Depends(get_db)):
    require_advice_enabled()
    value = await read_value(request, FocusAdviceCreate)
    return success(await FocusAdviceService(db).create(owner, value))


@router.get("/advice/{advice_id}")
async def read_advice(advice_id: str, owner=Depends(get_focus_owner), db=Depends(get_db)):
    require_advice_enabled()
    return success(await FocusAdviceService(db).get(owner, advice_path(advice_id)))


@router.post("/advice/{advice_id}/decision", openapi_extra=request_documentation(FocusAdviceDecision))
async def decide_advice(advice_id: str, request: Request, owner=Depends(get_focus_owner), db=Depends(get_db)):
    require_advice_enabled()
    value = await read_value(request, FocusAdviceDecision)
    return success(await FocusAdviceService(db).decide(owner, advice_path(advice_id), value))


@router.post("/advice/{advice_id}/applications", openapi_extra=request_documentation(FocusAdviceApplication))
async def apply_advice(advice_id: str, request: Request, owner=Depends(get_focus_owner), db=Depends(get_db)):
    require_advice_enabled()
    value = await read_value(request, FocusAdviceApplication)
    return success(await FocusAdviceService(db).apply(owner, advice_path(advice_id), value))
