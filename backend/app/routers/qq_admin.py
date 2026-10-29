"""Explicit, authenticated QQ controls. No wildcard proxy or service commands."""
import secrets
import json
import re
import logging
from uuid import uuid4
from pydantic import ValidationError

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from starlette.responses import JSONResponse

from app.config import Settings, get_settings
from app.schemas.common import success
from app.services.qq_admin import QqAdminBridge, QqAdminError
from app.schemas.qq_admin import SettingsPatch, UpgradePatch, TargetPatch, AutoPatch, ContextPatch

MAX_BODY_BYTES = 65536
logger = logging.getLogger(__name__)


def reject_constant(_):
    raise ValueError()


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError()
        result[key] = value
    return result


async def parse_body(request: Request, model):
    if request.headers.get('content-type', '').split(';')[0].strip().lower() != 'application/json':
        raise HTTPException(415, detail={'errorCode': 'JSON_REQUIRED'})
    try:
        declared = int(request.headers.get('content-length', '0'))
    except ValueError:
        raise HTTPException(400, detail={'errorCode': 'INVALID_JSON'}) from None
    if declared > MAX_BODY_BYTES:
        raise HTTPException(413, detail={'errorCode': 'BODY_TOO_LARGE'})
    chunks, size = [], 0
    async for chunk in request.stream():
        size += len(chunk)
        if size > MAX_BODY_BYTES:
            raise HTTPException(413, detail={'errorCode': 'BODY_TOO_LARGE'})
        chunks.append(chunk)
    try:
        value = json.loads(b''.join(chunks).decode('utf-8'), parse_constant=reject_constant, object_pairs_hook=unique_object)
        return model.model_validate(value).model_dump(exclude_unset=True)
    except (ValueError, UnicodeError, RecursionError, ValidationError):
        raise HTTPException(400, detail={'errorCode': 'INVALID_FIELD'}) from None


def require_qq_admin_key(request: Request, settings: Settings = Depends(get_settings)):
    expected = settings.API_SHARED_KEY.strip()
    actual = request.headers.get('x-api-key', '')
    if not expected or not secrets.compare_digest(actual.encode(), expected.encode()):
        raise HTTPException(401, detail={'errorCode': 'AUTH_REQUIRED', 'message': 'AUTH_REQUIRED'},
                            headers={'WWW-Authenticate': 'X-API-Key'})
    scoped = request.url.path.rsplit('/', 1)[-1] in {'context', 'participation', 'group-auto', 'runtime'}
    allowed = {'conversation'} if scoped else set()
    keys = list(request.query_params.keys())
    if any(key not in allowed or len(request.query_params.getlist(key)) != 1 for key in keys):
        raise HTTPException(400, detail={'errorCode': 'INVALID_FIELD'})


def no_cache(response: Response):
    response.headers['Cache-Control'] = 'no-store'


router = APIRouter(prefix='/api/v1/qq-admin', tags=['qq-admin'], dependencies=[Depends(require_qq_admin_key), Depends(no_cache)])


def get_bridge(settings: Settings = Depends(get_settings)) -> QqAdminBridge:
    return QqAdminBridge(settings)


@router.get('/capabilities')
async def capabilities(bridge: QqAdminBridge = Depends(get_bridge)):
    return success(bridge.capabilities())


async def reply(operation, *, action=None, scope='global', fields=()):
    try:
        response = JSONResponse(success(await operation), headers={'Cache-Control': 'no-store'})
    except QqAdminError as error:
        response = JSONResponse({'detail': {'errorCode': error.code, 'message': error.code,
            'operationMayHaveApplied': error.uncertain}}, status_code=error.status, headers={'Cache-Control': 'no-store'})
    if action:
        logger.info('qq_admin_control action=%s scope=%s fields=%s status=%s requestId=%s',
                    action, scope, ','.join(sorted(fields)), response.status_code, uuid4().hex)
    return response


@router.get('/overview')
async def overview(bridge: QqAdminBridge = Depends(get_bridge)):
    return await reply(bridge.overview())


@router.patch('/settings')
async def update_settings(request: Request, bridge: QqAdminBridge = Depends(get_bridge)):
    data = await parse_body(request, SettingsPatch)
    return await reply(bridge.update_settings(data), action='settings', fields=data)


@router.patch('/upgrade')
async def update_upgrade(request: Request, bridge: QqAdminBridge = Depends(get_bridge)):
    data = await parse_body(request, UpgradePatch)
    return await reply(bridge.update_upgrade(data), action='upgrade', fields=data)


@router.patch('/targets/{kind}/{target_id}')
async def update_target(kind: str, target_id: str, request: Request, bridge: QqAdminBridge = Depends(get_bridge)):
    if kind not in ('private', 'group') or not re.fullmatch(r'\d{5,12}', target_id, flags=re.ASCII):
        raise HTTPException(400, detail={'errorCode': 'INVALID_TARGET'})
    data = await parse_body(request, TargetPatch)
    return await reply(bridge.update_target(kind, target_id, data), action='target', scope=kind + ':' + target_id, fields=data)


def conversation_scope(value: str, *, group=False):
    if not re.fullmatch(r'(private|group):[0-9]{5,12}', value):
        raise HTTPException(400, detail={'errorCode': 'CONVERSATION_REQUIRED'})
    if group and not value.startswith('group:'):
        raise HTTPException(400, detail={'errorCode': 'GROUP_REQUIRED'})
    return value


@router.get('/runtime')
async def runtime(conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    return await reply(bridge.runtime(conversation_scope(conversation)))


@router.get('/group-auto')
async def group_auto(conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    return await reply(bridge.group_auto(conversation_scope(conversation, group=True)))


@router.patch('/group-auto')
async def update_group_auto(request: Request, conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    scope = conversation_scope(conversation, group=True)
    data = await parse_body(request, AutoPatch)
    return await reply(bridge.group_auto(scope, data), action='group-auto', scope=scope, fields=data)


@router.get('/context')
async def context(conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    return await reply(bridge.context(conversation_scope(conversation)))


@router.patch('/context')
async def update_context(request: Request, conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    scope = conversation_scope(conversation)
    data = await parse_body(request, ContextPatch)
    return await reply(bridge.context(scope, data), action='context', scope=scope, fields=data)


@router.get('/participation')
async def participation(conversation: str = '', bridge: QqAdminBridge = Depends(get_bridge)):
    return await reply(bridge.participation(conversation_scope(conversation, group=True)))
