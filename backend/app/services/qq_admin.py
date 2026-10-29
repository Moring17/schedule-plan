"""Fixed local QQ administration boundary; independent of App business databases."""
import asyncio
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import stat

import httpx
from pydantic import ValidationError

from app.config import Settings
from app.schemas.qq_admin import AccessView, RuntimeView, UpgradeView, SettingsView, AutoView, ContextView, ParticipationView

BASE_URL = 'http://127.0.0.1:13210'
MAX_RESPONSE_BYTES = 1024 * 1024
SAFE_UPSTREAM_ERRORS = frozenset({
    'INVALID_FIELD', 'INVALID_TEXT', 'INVALID_TARGET', 'INVALID_TARGET_SETTING', 'NOT_FOUND',
    'GROUP_REQUIRED', 'INVALID_UPGRADE_CONFIG', 'INVALID_AUTO_CONFIG', 'INVALID_AUTO_KEYWORDS',
    'INVALID_CONTEXT_CONFIG', 'STALE_TARGET_REFRESH_REQUIRED', 'STALE_UPGRADE_REFRESH_REQUIRED',
    'STALE_AUTO_REFRESH_REQUIRED', 'JSON_REQUIRED', 'INVALID_JSON', 'BODY_TOO_LARGE', 'UPGRADE_NOT_READY',
})


class QqAdminError(Exception):
    def __init__(self, code: str, status: int = 503, uncertain: bool = False):
        self.code, self.status, self.uncertain = code, status, uncertain
        super().__init__(code)


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def safe_error(value):
    return value if value is None or isinstance(value, str) and re.fullmatch(r'(?:MODEL|GATEWAY|REPLY|CONTEXT|UPGRADE|CHAT|GROUP|AUTO|MEDIA|HISTORY|MEMORY)_[A-Z0-9_]{1,55}', value) else 'OTHER'


class QqAdminBridge:
    def __init__(self, settings: Settings, *, transport: httpx.AsyncBaseTransport | None = None):
        self.settings, self.transport = settings, transport

    def _token(self) -> str:
        if not self.settings.QQ_ADMIN_ENABLED:
            raise QqAdminError('QQ_ADMIN_DISABLED')
        name = self.settings.QQ_ADMIN_TOKEN_FILE
        if not name or not Path(name).is_absolute():
            raise QqAdminError('QQ_ADMIN_TOKEN_UNAVAILABLE')
        try:
            fd = os.open(name, os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0))
            with os.fdopen(fd, 'rb') as file:
                info = os.fstat(file.fileno())
                if not stat.S_ISREG(info.st_mode) or info.st_size > 4096 or info.st_nlink != 1:
                    raise ValueError()
                if os.name != 'nt' and info.st_mode & 0o077:
                    raise ValueError()
                token = file.read(4097).decode('ascii').strip()
                if not token or len(token) > 4096 or any(c.isspace() for c in token):
                    raise ValueError()
                return token
        except (OSError, ValueError, UnicodeError):
            raise QqAdminError('QQ_ADMIN_TOKEN_UNAVAILABLE') from None

    def capabilities(self) -> dict:
        try:
            self._token()
            reason = None
        except QqAdminError as error:
            reason = error.code
        return {'schemaVersion': 1, 'available': reason is None, 'reason': reason}

    def _client(self):
        return httpx.AsyncClient(base_url=BASE_URL, headers={'Authorization': 'Bearer ' + self._token()},
            timeout=httpx.Timeout(5, connect=2, pool=2, write=2), trust_env=False,
            follow_redirects=False, transport=self.transport)

    async def _fetch(self, client, route, *, method='GET', body=None, params=None):
        try:
            async with client.stream(method, route, json=body, params=params) as response:
                if response.status_code == 401:
                    raise QqAdminError('QQ_ADMIN_AUTH_FAILED')
                if 300 <= response.status_code < 400:
                    raise QqAdminError('QQ_ADMIN_REDIRECT_REJECTED', 502, method != 'GET')
                chunks, size = [], 0
                async for chunk in response.aiter_bytes():
                    size += len(chunk)
                    if size > MAX_RESPONSE_BYTES:
                        raise QqAdminError('QQ_ADMIN_RESPONSE_TOO_LARGE', 502, method != 'GET')
                    chunks.append(chunk)
                try:
                    value = json.loads(b''.join(chunks))
                except (ValueError, UnicodeError, RecursionError):
                    raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, method != 'GET') from None
                if response.status_code >= 400:
                    code = value.get('error') if isinstance(value, dict) else None
                    if code not in SAFE_UPSTREAM_ERRORS:
                        code = 'QQ_ADMIN_UPSTREAM_REJECTED' if response.status_code < 500 else 'QQ_ADMIN_UPSTREAM_ERROR'
                    status = response.status_code if 400 <= response.status_code < 500 else 502
                    raise QqAdminError(code, status, method != 'GET' and response.status_code >= 500)
                if not isinstance(value, dict):
                    raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, method != 'GET')
                return value
        except httpx.TimeoutException:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, method != 'GET') from None
        except httpx.RequestError:
            raise QqAdminError('QQ_ADMIN_UNREACHABLE', 503, method != 'GET') from None

    async def overview(self):
        async with self._client() as client:
            async def read(resource, route, model=None):
                try:
                    data = await self._fetch(client, route)
                    if model:
                        data = model.model_validate(data).model_dump(by_alias=True)
                    elif data.get('status') != 'ok':
                        raise ValueError()
                    return resource, data, None, timestamp()
                except (ValidationError, ValueError):
                    return resource, None, QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502), timestamp()
                except QqAdminError as error:
                    return resource, None, error, timestamp()
            try:
                async with asyncio.timeout(8):
                    rows = await asyncio.gather(read('health', '/health'), read('access', '/api/v1/access', AccessView),
                        read('upgrade', '/api/v1/upgrade', UpgradeView), read('status', '/api/v1/status', RuntimeView))
            except TimeoutError:
                raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504) from None
        data = {key: value for key, value, _, _ in rows}
        errors = [{'resource': key, 'errorCode': error.code, 'httpStatus': error.status} for key, _, error, _ in rows if error]
        if len(errors) == len(rows):
            raise next(error for _, _, error, _ in rows if error)
        runtime = data['status']
        if runtime:
            for name in ['lastError', 'memoryError', 'historyError']:
                runtime[name] = safe_error(runtime[name])
        return {'schemaVersion': 1, 'fetchedAt': timestamp(), 'observedAt': {key: at for key, _, _, at in rows},
            'serviceReachable': data['health'] is not None or any(data[k] is not None for k in ['access', 'upgrade', 'status']),
            'gateway': runtime['gateway'] if runtime else None, 'runtime': runtime,
            'global': data['access']['global'] if data['access'] else None,
            'targets': data['access']['items'] if data['access'] else None, 'upgrade': data['upgrade'], 'errors': errors}

    async def update_settings(self, body):
        written = False
        try:
            async with asyncio.timeout(8), self._client() as client:
                await self._fetch(client, '/api/v1/settings', method='PATCH', body=body)
                written = True
                result = await self._fetch(client, '/api/v1/access')
                return SettingsView.model_validate(result.get('global')).model_dump()
        except QqAdminError as error:
            error.uncertain = error.uncertain or written
            raise
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, True) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, written) from None

    async def runtime(self, scope):
        """A scoped read, never the owner's fallback status or private context."""
        try:
            async with asyncio.timeout(8), self._client() as client:
                access = AccessView.model_validate(await self._fetch(client, '/api/v1/access'))
                if not any(item.key == scope and not item.removed for item in access.items):
                    raise QqAdminError('NOT_FOUND', 404)
                value = await self._fetch(client, '/api/v1/status', params={'conversation': scope})
                target = value.get('conversation')
                if not isinstance(target, dict) or target.get('key') != scope:
                    raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502)
                result = RuntimeView.model_validate(value).model_dump()
                for field in ['lastError', 'memoryError', 'historyError']:
                    result[field] = safe_error(result[field])
                return {'conversation': scope, 'observedAt': timestamp(), 'runtime': result}
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502) from None

    async def update_upgrade(self, body):
        written = False
        try:
            async with asyncio.timeout(8), self._client() as client:
                await self._fetch(client, '/api/v1/upgrade', method='PATCH', body=body)
                written = True
                result = await self._fetch(client, '/api/v1/upgrade')
                return UpgradeView.model_validate(result).model_dump()
        except QqAdminError as error:
            error.uncertain = error.uncertain or written
            raise
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, True) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, written) from None

    async def update_target(self, kind, target_id, body):
        written = False
        try:
            async with asyncio.timeout(8), self._client() as client:
                await self._fetch(client, f'/api/v1/access/targets/{kind}/{target_id}', method='PATCH', body=body)
                written = True
                access = AccessView.model_validate(await self._fetch(client, '/api/v1/access'))
                item = next((item for item in access.items if item.key == kind + ':' + target_id), None)
                if item is None:
                    raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, True)
                return item.model_dump()
        except QqAdminError as error:
            error.uncertain = error.uncertain or written
            raise
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, True) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, written) from None

    async def group_auto(self, scope, body=None):
        attempted, written = False, False
        try:
            async with asyncio.timeout(8), self._client() as client:
                params = {'conversation': scope}
                if body is not None:
                    attempted = True
                    await self._fetch(client, '/api/v1/group-auto', method='PATCH', body=body, params=params)
                    written = True
                result = AutoView.model_validate(await self._fetch(client, '/api/v1/group-auto', params=params)).model_dump()
                if body is not None:
                    access = AccessView.model_validate(await self._fetch(client, '/api/v1/access'))
                    item = next((item for item in access.items if item.key == scope), None)
                    if item is None:
                        raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, True)
                    result['target'] = item.model_dump()
                return result
        except QqAdminError as error:
            # A successful write followed by a failed readback is not a rollback.
            error.uncertain = error.uncertain or written
            raise
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, attempted) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, attempted) from None

    async def context(self, scope, body=None):
        attempted, written = False, False
        try:
            async with asyncio.timeout(8), self._client() as client:
                params = {'conversation': scope}
                if body is not None:
                    attempted = True
                    await self._fetch(client, '/api/v1/context', method='PATCH', body=body, params=params)
                    written = True
                return ContextView.model_validate(await self._fetch(client, '/api/v1/context', params=params)).model_dump()
        except QqAdminError as error:
            error.uncertain = error.uncertain or written
            raise
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504, attempted) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502, attempted) from None

    async def participation(self, scope):
        try:
            async with asyncio.timeout(8), self._client() as client:
                value = await self._fetch(client, '/api/v1/participation', params={'conversation': scope})
                result = ParticipationView.model_validate(value).model_dump()
                result['budgetPeriod'] = 'all-time'
                return result
        except TimeoutError:
            raise QqAdminError('QQ_ADMIN_UPSTREAM_TIMEOUT', 504) from None
        except ValidationError:
            raise QqAdminError('QQ_ADMIN_INVALID_RESPONSE', 502) from None
