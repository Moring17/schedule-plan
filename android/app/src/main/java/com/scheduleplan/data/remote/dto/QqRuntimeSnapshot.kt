package com.scheduleplan.data.remote.dto

import com.google.gson.JsonObject

/** Only scoped runtime metadata; no messages, model configuration or raw provider errors. */
data class QqRuntimeSnapshot(
    val conversation: String,
    val observedAt: String,
    val gatewayConnected: Boolean,
    val qqOnline: Boolean,
    val busy: Boolean,
    val lastError: String?,
    val memoryError: String?,
    val historyError: String?
) {
    companion object {
        fun parse(value: JsonObject, expectedScope: String): QqRuntimeSnapshot {
            val scope = value.requiredString("conversation")
            check(scope == expectedScope && Regex("^(private|group):[0-9]{5,12}$").matches(scope))
            val runtime = requireNotNull(value.objectOrNull("runtime"))
            val gateway = requireNotNull(runtime.objectOrNull("gateway"))
            fun error(key: String): String? {
                val item = runtime.get(key) ?: return null
                if (item.isJsonNull) return null
                val code = runtime.requiredString(key)
                return code.takeIf { Regex("(?:MODEL|GATEWAY|REPLY|CONTEXT|UPGRADE|CHAT|GROUP|AUTO|MEDIA|HISTORY|MEMORY)_[A-Z0-9_]{1,55}").matches(it) } ?: "OTHER"
            }
            return QqRuntimeSnapshot(scope, value.requiredString("observedAt"), gateway.requiredBoolean("connected"),
                gateway.requiredBoolean("online"), runtime.requiredBoolean("busy"), error("lastError"), error("memoryError"), error("historyError"))
        }
    }
}
