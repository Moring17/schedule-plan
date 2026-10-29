package com.scheduleplan.ui.screens.qqadmin

/** User-facing explanations stay separate from transport parsing and control writes. */
internal fun qqRuntimeErrorText(code: String): String = when (code) {
    "MODEL_EMPTY_RESPONSE" -> "模型未返回有效正文，本次未发送回复。"
    "MODEL_OUTPUT_TRUNCATED" -> "模型输出被截断，本次未发送不完整的回复。"
    "MODEL_TOOL_RESPONSE_INVALID", "UPGRADE_INVALID_RESPONSE" -> "模型结果未通过结构校验，本次未发送回复。"
    "MODEL_CONNECTION_FAILED" -> "模型服务连接失败。"
    "REPLY_SEND_FAILED", "GATEWAY_REJECTED_REQUEST", "GATEWAY_REQUEST_FAILED" -> "回复或网关动作发送失败，请检查网关。"
    "GATEWAY_CONNECTION_FAILED" -> "QQ 网关事件连接失败。"
    "UPGRADE_CALL_QUOTA" -> "模型请求已达到每小时或每日上限。"
    "UPGRADE_TOKEN_QUOTA" -> "当日 Token 额度不足，新的请求已被阻止。"
    "UPGRADE_INPUT_BUDGET_EXCEEDED", "CONTEXT_BUDGET_EXCEEDED" -> "本次上下文超过输入预算，回复被阻止。"
    "UPGRADE_MODEL_COOLDOWN" -> "模型请求仍在冷却期。"
    "GROUP_HISTORY_UNAVAILABLE" -> "群历史读取失败，可能只使用当前消息继续处理。"
    "MEMORY_EXTRACTION_FAILED" -> "记忆维护失败，请与回复发送状态分别核对。"
    else -> if (Regex("MODEL_HTTP_[1-5][0-9]{2}").matches(code)) "模型服务返回错误，请检查供应商状态。"
        else "最近一次处理记录了错误，请结合错误码排查。"
}

internal fun qqRuntimeReadFailure(code: String): String = when (code) {
    "QQ_ADMIN_NOT_AVAILABLE" -> "服务器尚未部署会话状态接口；已有配置控制仍可使用。"
    "NOT_FOUND" -> "当前会话已不在准入列表，请刷新服务器状态。"
    "AUTH_REQUIRED" -> "读取会话状态认证失败，请检查 App 后端密钥。"
    else -> "当前会话状态读取失败；未使用默认私聊状态替代，请刷新重试。"
}
