"""Public QQ management HTTP contract against a synthetic external transport only."""
from fastapi import FastAPI
from fastapi.testclient import TestClient
import httpx
import json
import logging
import pytest

from app.config import Settings, get_settings
from app.routers.qq_admin import router, get_bridge
from app.services.qq_admin import QqAdminBridge


def application(settings):
    app = FastAPI()
    app.dependency_overrides[get_settings] = lambda: settings
    app.include_router(router)
    return app


def test_capabilities_require_key_even_without_legacy_middleware():
    settings = Settings(_env_file=None, API_SHARED_KEY="synthetic-app-key")
    with TestClient(application(settings)) as client:
        assert client.get('/api/v1/qq-admin/capabilities').status_code == 401
        assert client.get('/api/v1/qq-admin/capabilities', headers={'X-API-Key': 'wrong'}).status_code == 401
        response = client.get('/api/v1/qq-admin/capabilities', headers={'X-API-Key': 'synthetic-app-key'})
        assert response.status_code == 200
        assert response.json()['data']['available'] is False
        assert response.json()['data']['reason'] == 'QQ_ADMIN_DISABLED'
        settings.API_SHARED_KEY = ''
        assert client.get('/api/v1/qq-admin/capabilities', headers={'X-API-Key': 'synthetic-app-key'}).status_code == 401


HEADERS = {'X-API-Key': 'synthetic-app-key'}
FEATURES = {'conversationMemory': True, 'personaMemory': True, 'relationships': True,
            'natural': True, 'probability': False, 'shadow': False}
POLICY = {'nicknames': ['小鲸鱼'], 'keywords': ['鲸鱼'], 'debounceMs': 2000, 'maxWaitMs': 5000,
          'followupSeconds': 60, 'followupTurns': 2, 'followupMaxSeconds': 180, 'cooldownSeconds': 60,
          'maxPerHour': 6, 'maxPerDay': 24, 'maxTokensPerDay': 262144, 'inputTokens': 16384, 'outputTokens': 4096}
GLOBAL = {'replyPaused': False, 'extractionEnabled': True, 'workingEnabled': True, 'imageReadingEnabled': True}
TARGET = {'key': 'group:20001', 'kind': 'group', 'target_id': '20001', 'name': '合成验证群',
          'enabled': True, 'paused': False, 'removed': False, 'version': 9, 'auto_enabled': True, 'history_limit': 100}
UPGRADE = {'version': 8, 'enabled': True, 'conversations': ['group:20001'], 'features': FEATURES, 'policy': POLICY}


def upstream(request):
    values = {
        '/health': {'status': 'ok', 'service': 'ai-companion'},
        '/api/v1/access': {'items': [{**TARGET, 'role_override': 'SENSITIVE_SYNTHETIC_CONTENT'}], 'global': GLOBAL},
        '/api/v1/upgrade': UPGRADE,
        '/api/v1/status': {'gateway': {'connected': False, 'online': False}, 'busy': False, 'globalBusy': False,
                           'lastError': None, 'memoryError': None, 'historyError': None,
                           'context': {'content': 'SENSITIVE_SYNTHETIC_CONTENT'}, 'media': {'last': 'SENSITIVE_SYNTHETIC_CONTENT'}},
    }
    return httpx.Response(200, json=values[request.url.path])


def connected_app(tmp_path, handler=upstream):
    token = tmp_path / 'qq-token'
    token.write_text('synthetic-qq-token')
    token.chmod(0o600)
    settings = Settings(_env_file=None, API_SHARED_KEY='synthetic-app-key', QQ_ADMIN_ENABLED=True, QQ_ADMIN_TOKEN_FILE=str(token))
    app = application(settings)
    app.dependency_overrides[get_bridge] = lambda: QqAdminBridge(settings, transport=httpx.MockTransport(handler))
    return app


def test_overview_uses_fixed_private_upstream_and_excludes_sensitive_fields(tmp_path):
    requests = []
    def handler(request):
        requests.append(request)
        assert request.url.host == '127.0.0.1' and request.url.port == 13210
        assert request.headers['Authorization'] == 'Bearer synthetic-qq-token'
        assert 'x-api-key' not in request.headers and 'origin' not in request.headers
        assert not request.url.query
        return upstream(request)
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.get('/api/v1/qq-admin/overview', headers={**HEADERS, 'Origin': 'https://mobile.invalid'})
    assert response.status_code == 200
    result = response.json()['data']
    assert result['serviceReachable'] is True
    assert result['gateway'] == {'connected': False, 'online': False}
    assert result['upgrade']['version'] == 8
    assert result['targets'][0]['key'] == 'group:20001'
    assert result['errors'] == []
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text
    assert 'synthetic-qq-token' not in response.text
    assert sorted(r.url.path for r in requests) == ['/api/v1/access', '/api/v1/status', '/api/v1/upgrade', '/health']


def test_settings_save_reads_actual_state_and_works_when_qq_is_offline(tmp_path):
    writes = []
    def handler(request):
        if request.method == 'PATCH':
            assert request.url.path == '/api/v1/settings'
            writes.append(json.loads(request.content))
            return httpx.Response(200, json={**GLOBAL, 'imageReadingEnabled': False})
        assert request.url.path == '/api/v1/access'
        return httpx.Response(200, json={'items': [TARGET], 'global': {**GLOBAL, 'imageReadingEnabled': False}})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.patch('/api/v1/qq-admin/settings', headers=HEADERS, json={'imageReadingEnabled': False})
    assert response.status_code == 200
    assert response.json()['data']['imageReadingEnabled'] is False
    assert writes == [{'imageReadingEnabled': False}]


@pytest.mark.parametrize('scope', ['group:20001', 'private:10001'])
def test_runtime_reads_selected_conversation_and_sanitizes_errors_without_owner_fallback(tmp_path, scope):
    seen = []
    kind, target_id = scope.split(':')
    target = {**TARGET, 'key': scope, 'kind': kind, 'target_id': target_id}
    def handler(request):
        seen.append((request.url.path, str(request.url.query)))
        assert request.method == 'GET'
        if request.url.path == '/api/v1/access':
            return httpx.Response(200, json={'global': GLOBAL, 'items': [target]})
        assert request.url.path == '/api/v1/status'
        assert request.url.params['conversation'] == scope
        return httpx.Response(200, json={
            'conversation': {**target, 'role_override': 'SENSITIVE_SYNTHETIC_CONTENT'},
            'gateway': {'connected': True, 'online': True}, 'busy': False, 'globalBusy': False,
            'lastError': 'MODEL_TOOL_RESPONSE_INVALID', 'memoryError': 'MEMORY_EXTRACTION_FAILED',
            'historyError': 'GROUP_HISTORY_UNAVAILABLE', 'context': {'prompt': 'SENSITIVE_SYNTHETIC_CONTENT'}})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.get('/api/v1/qq-admin/runtime', params={'conversation': scope}, headers=HEADERS)
    assert response.status_code == 200
    result = response.json()['data']
    assert result['conversation'] == scope
    assert result['runtime']['lastError'] == 'MODEL_TOOL_RESPONSE_INVALID'
    assert result['runtime']['memoryError'] == 'MEMORY_EXTRACTION_FAILED'
    assert result['runtime']['historyError'] == 'GROUP_HISTORY_UNAVAILABLE'
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text
    assert len(seen) == 2


def test_runtime_requires_app_key_before_any_upstream_request(tmp_path):
    app = connected_app(tmp_path, lambda _: pytest.fail('unauthenticated request reached upstream'))
    with TestClient(app) as client:
        path = '/api/v1/qq-admin/runtime?conversation=group:20001'
        assert client.get(path).status_code == 401
        assert client.get(path, headers={'X-API-Key': 'wrong'}).status_code == 401
        app.dependency_overrides[get_settings]().API_SHARED_KEY = ''
        assert client.get(path, headers=HEADERS).status_code == 401


@pytest.mark.parametrize('query', ['', '?conversation=group:20001&conversation=group:20002', '?conversation=group:20001&url=evil', '?conversation=group:abc'])
def test_runtime_requires_one_explicit_valid_scope(tmp_path, query):
    with TestClient(connected_app(tmp_path, lambda _: pytest.fail('invalid scope reached upstream'))) as client:
        assert client.get('/api/v1/qq-admin/runtime' + query, headers=HEADERS).status_code == 400


@pytest.mark.parametrize('target', [None, {**TARGET, 'removed': True}])
def test_runtime_rejects_unlisted_or_removed_targets(tmp_path, target):
    def handler(request):
        assert request.url.path == '/api/v1/access'
        return httpx.Response(200, json={'global': GLOBAL, 'items': [target] if target else []})
    with TestClient(connected_app(tmp_path, handler)) as client:
        result = client.get('/api/v1/qq-admin/runtime?conversation=group:20001', headers=HEADERS)
    assert result.status_code == 404


def test_runtime_rejects_an_upstream_owner_response_for_a_group(tmp_path):
    def handler(request):
        if request.url.path == '/api/v1/access': return upstream(request)
        value = upstream(request).json()
        value['conversation'] = {'key': 'private:10001'}
        return httpx.Response(200, json=value)
    with TestClient(connected_app(tmp_path, handler)) as client:
        assert client.get('/api/v1/qq-admin/runtime?conversation=group:20001', headers=HEADERS).status_code == 502


def test_upgrade_conflict_preserves_http_status_and_does_not_retry(tmp_path):
    writes = []
    def handler(request):
        assert request.url.path == '/api/v1/upgrade'
        writes.append(json.loads(request.content))
        return httpx.Response(409, json={'error': 'STALE_UPGRADE_REFRESH_REQUIRED', 'private': 'SENSITIVE_SYNTHETIC_CONTENT'})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.patch('/api/v1/qq-admin/upgrade', headers=HEADERS,
            json={'version': 8, 'features': {'natural': False}})
    assert response.status_code == 409
    assert response.json()['detail']['errorCode'] == 'STALE_UPGRADE_REFRESH_REQUIRED'
    assert response.json()['detail']['operationMayHaveApplied'] is False
    assert writes == [{'version': 8, 'features': {'natural': False}}]
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text


def test_pause_uses_target_version_and_verifies_target_readback(tmp_path):
    writes = []
    def handler(request):
        if request.method == 'PATCH':
            assert request.url.path == '/api/v1/access/targets/group/20001'
            writes.append(json.loads(request.content))
            return httpx.Response(200, json={'item': {**TARGET, 'paused': True, 'version': 10}})
        assert request.url.path == '/api/v1/access'
        return httpx.Response(200, json={'items': [{**TARGET, 'paused': True, 'version': 10}], 'global': GLOBAL})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.patch('/api/v1/qq-admin/targets/group/20001', headers=HEADERS, json={'version': 9, 'paused': True})
    assert response.status_code == 200
    assert response.json()['data']['paused'] is True
    assert response.json()['data']['version'] == 10
    assert writes == [{'version': 9, 'paused': True}]


AUTO = {'version': 4, 'enabled': True, 'keywords': ['小鲸鱼'], 'activeSeconds': 300, 'initialMessages': 15,
        'recheckMessages': 10, 'recheckSeconds': 60, 'lookbackMinutes': 30, 'historyLimit': 100,
        'maxBytes': 1048576, 'modelCooldownSeconds': 180, 'maxPerHour': 6, 'maxPerDay': 24, 'inputTokens': 16384}


def test_group_auto_returns_safe_config_and_refreshes_both_versions_after_patch(tmp_path):
    writes = []
    def handler(request):
        if request.url.path == '/api/v1/access':
            return httpx.Response(200, json={'items': [{**TARGET, 'version': 10, 'auto_enabled': False}], 'global': GLOBAL})
        assert request.url.params['conversation'] == 'group:20001'
        if request.method == 'PATCH':
            writes.append(json.loads(request.content))
        return httpx.Response(200, json={'config': {**AUTO, 'version': 5 if writes else 4, 'enabled': not bool(writes)},
            'stats': {'observed': 2, 'recent': 1, 'newMessages': 1, 'nextCheckAt': None, 'calls': []},
            'logs': [{'content': 'SENSITIVE_SYNTHETIC_CONTENT'}]})
    with TestClient(connected_app(tmp_path, handler)) as client:
        read = client.get('/api/v1/qq-admin/group-auto?conversation=group%3A20001', headers=HEADERS)
        assert read.status_code == 200
        assert 'SENSITIVE_SYNTHETIC_CONTENT' not in read.text
        response = client.patch('/api/v1/qq-admin/group-auto?conversation=group%3A20001', headers=HEADERS,
            json={'version': 4, 'enabled': False})
    assert response.status_code == 200
    assert response.json()['data']['config']['version'] == 5
    assert response.json()['data']['target']['version'] == 10
    assert writes == [{'version': 4, 'enabled': False}]


CONTEXT = {'contextTokens': 65536, 'outputTokens': 2048, 'headroomTokens': 2048, 'pressureRatio': 0.8,
           'retainRatio': 0.55, 'memoryTokens': 8192, 'archiveTokens': 4096}


def test_context_reads_only_config_and_only_writes_supported_capacity(tmp_path):
    writes = []
    def handler(request):
        assert request.url.path == '/api/v1/context'
        assert request.url.params['conversation'] == 'group:20001'
        if request.method == 'PATCH':
            writes.append(json.loads(request.content))
        return httpx.Response(200, json={'config': {**CONTEXT, 'contextTokens': 131072 if writes else 65536},
            'last': {'content': 'SENSITIVE_SYNTHETIC_CONTENT'}, 'lastMemoryExtraction': 'SENSITIVE_SYNTHETIC_CONTENT'})
    with TestClient(connected_app(tmp_path, handler)) as client:
        read = client.get('/api/v1/qq-admin/context?conversation=group%3A20001', headers=HEADERS)
        assert read.status_code == 200
        assert 'SENSITIVE_SYNTHETIC_CONTENT' not in read.text
        response = client.patch('/api/v1/qq-admin/context?conversation=group%3A20001', headers=HEADERS, json={'contextTokens': 131072})
    assert response.status_code == 200
    assert response.json()['data']['config']['contextTokens'] == 131072
    assert writes == [{'contextTokens': 131072}]


def test_participation_exposes_cumulative_budget_without_candidate_identities(tmp_path):
    def handler(request):
        assert request.url.path == '/api/v1/participation'
        return httpx.Response(200, json={'enabled': True, 'features': FEATURES,
            'participation': {'pending': 0, 'window': {'author': 'SENSITIVE_SYNTHETIC_CONTENT', 'remaining': 1, 'expires': 123, 'hardEnd': 456},
                'candidates': [{'author': 'SENSITIVE_SYNTHETIC_CONTENT', 'reason': 'mention'}]},
            'budget': [{'status': 'completed', 'calls': 2, 'tokens': 180, 'promptTokens': 150, 'completionTokens': 30}]})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.get('/api/v1/qq-admin/participation?conversation=group%3A20001', headers=HEADERS)
    assert response.status_code == 200
    assert response.json()['data']['budgetPeriod'] == 'all-time'
    assert response.json()['data']['budget'][0]['calls'] == 2
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text
    assert 'candidates' not in response.json()['data']['participation']


@pytest.mark.parametrize('route,payload', [
    ('settings', {}), ('settings', {'replyPaused': 'false'}), ('settings', {'replyPaused': 1}),
    ('settings', {'imageReadingEnabled': None}), ('settings', {'arbitraryUrl': 'SENSITIVE_SYNTHETIC_CONTENT'}),
    ('upgrade', {'version': 8}), ('upgrade', {'version': True, 'enabled': True}),
    ('upgrade', {'version': 8, 'features': {'probability': True, 'shadow': True}}),
    ('upgrade', {'version': 8, 'features': {'natural': None}}),
    ('upgrade', {'version': 8, 'conversations': ['group:20001', 'group:20001']}),
    ('upgrade', {'version': 8, 'policy': {'maxPerHour': 31}}),
    ('upgrade', {'version': 8, 'policy': {'debounceMs': 3000, 'maxWaitMs': 1000}}),
    ('group-auto?conversation=group:20001', {'version': 4, 'inputTokens': 4096}),
    ('context?conversation=group:20001', {'contextTokens': 49152}),
    ('context?conversation=group:20001', {'contextTokens': 65536.0}),
])
def test_rejected_inputs_never_contact_upstream(tmp_path, route, payload):
    def forbidden(_):
        pytest.fail('Invalid control must be rejected before contacting QQ')
    with TestClient(connected_app(tmp_path, forbidden)) as client:
        response = client.patch('/api/v1/qq-admin/' + route, headers=HEADERS, json=payload)
    assert response.status_code == 400
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text


def test_public_api_rejects_arbitrary_proxy_and_missing_scopes(tmp_path):
    with TestClient(connected_app(tmp_path, lambda _: pytest.fail('Unexpected upstream request'))) as client:
        for path in ('context', 'group-auto', 'participation'):
            assert client.get('/api/v1/qq-admin/' + path, headers=HEADERS).status_code == 400
        assert client.get('/api/v1/qq-admin/group-auto?conversation=private:10001', headers=HEADERS).status_code == 400
        for path in ('proxy/http://external.invalid', 'messages', 'service/restart', 'send_group_msg'):
            assert client.get('/api/v1/qq-admin/' + path, headers=HEADERS).status_code == 404


def test_invalid_json_and_chunked_payload_limits_do_not_leak_or_write(tmp_path):
    with TestClient(connected_app(tmp_path, lambda _: pytest.fail('Unexpected upstream request'))) as client:
        path = '/api/v1/qq-admin/settings'
        assert client.patch(path, headers=HEADERS, content='{}').status_code == 415
        for raw in ('[]', '{"replyPaused":false,"replyPaused":true}', '{"replyPaused":NaN}'):
            assert client.patch(path, headers={**HEADERS, 'Content-Type': 'application/json'}, content=raw).status_code == 400
        result = client.patch(path, headers={**HEADERS, 'Content-Type': 'application/json'}, content=iter([b' ' * 65536, b' ']))
        assert result.status_code == 413


def test_write_timeout_is_uncertain_and_not_retried(tmp_path):
    writes = []
    def handler(request):
        writes.append(request.method)
        raise httpx.ReadTimeout('SENSITIVE_SYNTHETIC_CONTENT', request=request)
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.patch('/api/v1/qq-admin/settings', headers=HEADERS, json={'replyPaused': True})
    assert response.status_code == 504
    assert response.json()['detail']['operationMayHaveApplied'] is True
    assert writes == ['PATCH']
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text


def test_successful_group_write_with_failed_readback_is_still_uncertain(tmp_path):
    def handler(request):
        if request.method == 'PATCH':
            return httpx.Response(200, json={'config': AUTO})
        return httpx.Response(404, json={'error': 'NOT_FOUND'})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.patch('/api/v1/qq-admin/group-auto?conversation=group:20001', headers=HEADERS, json={'version': 4, 'enabled': False})
    assert response.status_code == 404
    assert response.json()['detail']['operationMayHaveApplied'] is True


def test_overview_partial_failure_does_not_fabricate_false_configuration(tmp_path):
    def handler(request):
        if request.url.path == '/api/v1/upgrade':
            return httpx.Response(500, json={'error': 'SENSITIVE_SYNTHETIC_CONTENT'})
        return upstream(request)
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.get('/api/v1/qq-admin/overview', headers=HEADERS)
    assert response.status_code == 200
    assert response.json()['data']['upgrade'] is None
    assert response.json()['data']['global']['replyPaused'] is False
    assert response.json()['data']['errors'][0]['errorCode'] == 'QQ_ADMIN_UPSTREAM_ERROR'
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text


def test_unknown_or_duplicate_query_parameters_are_rejected_before_upstream(tmp_path):
    with TestClient(connected_app(tmp_path, lambda _: pytest.fail('Unexpected upstream request'))) as client:
        for path in ('overview?url=http://external.invalid', 'context?conversation=group:20001&conversation=group:20002'):
            assert client.get('/api/v1/qq-admin/' + path, headers=HEADERS).status_code == 400


def test_upstream_auth_failure_is_distinct_from_app_auth_and_contains_no_private_error(tmp_path):
    with TestClient(connected_app(tmp_path, lambda _: httpx.Response(401, json={'error': 'SENSITIVE_SYNTHETIC_CONTENT'}))) as client:
        response = client.patch('/api/v1/qq-admin/settings', headers=HEADERS, json={'replyPaused': True})
    assert response.status_code == 503
    assert response.json()['detail']['errorCode'] == 'QQ_ADMIN_AUTH_FAILED'
    assert response.json()['detail']['operationMayHaveApplied'] is False
    assert 'SENSITIVE_SYNTHETIC_CONTENT' not in response.text


def test_redirect_never_forwards_bearer_to_another_host(tmp_path):
    requests = []
    def handler(request):
        requests.append(request)
        return httpx.Response(307, headers={'Location': 'https://external.invalid/private'})
    with TestClient(connected_app(tmp_path, handler)) as client:
        response = client.get('/api/v1/qq-admin/overview', headers=HEADERS)
    assert response.status_code == 502
    assert response.json()['detail']['errorCode'] == 'QQ_ADMIN_REDIRECT_REJECTED'
    assert all(request.url.host == '127.0.0.1' for request in requests)


def test_unavailable_token_is_reported_without_file_path_or_network(tmp_path):
    settings = Settings(_env_file=None, API_SHARED_KEY='synthetic-app-key', QQ_ADMIN_ENABLED=True,
                        QQ_ADMIN_TOKEN_FILE=str(tmp_path / 'SENSITIVE_SYNTHETIC_PATH'))
    with TestClient(application(settings)) as client:
        response = client.get('/api/v1/qq-admin/capabilities', headers=HEADERS)
        assert response.json()['data']['available'] is False
        assert response.json()['data']['reason'] == 'QQ_ADMIN_TOKEN_UNAVAILABLE'
        assert 'SENSITIVE_SYNTHETIC_PATH' not in response.text
        assert client.get('/api/v1/qq-admin/overview', headers=HEADERS).status_code == 503


def test_malformed_or_oversized_upstream_response_has_a_safe_failure(tmp_path):
    for payload in (b'{"bad":NaN}', b'x' * (1024 * 1024 + 1)):
        def handler(_):
            return httpx.Response(200, content=payload)
        with TestClient(connected_app(tmp_path, handler)) as client:
            result = client.get('/api/v1/qq-admin/overview', headers=HEADERS)
        assert result.status_code == 502
        assert result.json()['detail']['errorCode'] in ('QQ_ADMIN_INVALID_RESPONSE', 'QQ_ADMIN_RESPONSE_TOO_LARGE')


def test_nonfinite_upstream_capacity_is_rejected_without_server_exception(tmp_path):
    payload = json.dumps({'config': {**CONTEXT, 'pressureRatio': float('nan')}}).encode()
    with TestClient(connected_app(tmp_path, lambda _: httpx.Response(200, content=payload))) as client:
        response = client.get('/api/v1/qq-admin/context?conversation=group:20001', headers=HEADERS)
    assert response.status_code == 502
    assert response.json()['detail']['errorCode'] == 'QQ_ADMIN_INVALID_RESPONSE'


def test_control_audit_records_metadata_without_payload_or_credentials(tmp_path, caplog):
    def handler(request):
        if request.method == 'PATCH':
            return httpx.Response(200, json=GLOBAL)
        return httpx.Response(200, json={'items': [TARGET], 'global': GLOBAL})
    with caplog.at_level(logging.INFO, logger='app.routers.qq_admin'), TestClient(connected_app(tmp_path, handler)) as client:
        assert client.patch('/api/v1/qq-admin/settings', headers=HEADERS, json={'replyPaused': True}).status_code == 200
    assert 'qq_admin_control' in caplog.text
    assert 'synthetic-qq-token' not in caplog.text
    assert 'synthetic-app-key' not in caplog.text
