package com.scheduleplan.data.focus

import com.google.gson.annotations.SerializedName
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.sync.focus.FocusSyncCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** Only persisted COMPLETE sync metadata can supply the remote review identity. */
data class FocusReviewContext(
    @SerializedName("server_session_id") val serverSessionId: Long,
    @SerializedName("client_session_id") val clientSessionId: String,
    @SerializedName("client_updated_at") val clientUpdatedAt: String
)

data class FocusReviewState(
    val context: FocusReviewContext? = null,
    val message: String = "正在确认本次专注的同步状态…"
)

@Singleton
class FocusReviewContextProvider @Inject constructor(private val db: AppDatabase) {
    fun observe(localSessionId: Long): Flow<FocusReviewState> = combine(
        db.focusSessionDao().observeSession(localSessionId),
        db.focusSyncDao().observeState(localSessionId)
    ) { row, sync ->
        when {
            !BuildConfig.BACKEND_ENABLED -> FocusReviewState(message = "此构建未启用后端，暂不能读取专注摘要。")
            row == null || row.session.id != localSessionId -> FocusReviewState(message = "本次专注不存在。")
            row.session.status !in setOf("COMPLETED", "ENDED") || row.session.endedAt == null ->
                FocusReviewState(message = "专注结束后才能复盘。")
            sync == null -> FocusReviewState(message = if (!BuildConfig.FOCUS_SYNC_ENABLED)
                "专注同步未启用，本次暂不能读取后端摘要。" else "本次专注尚未同步；同步完成后才能读取摘要。")
            sync.backendIdentity != BuildConfig.API_BASE_URL ->
                FocusReviewState(message = "同步记录来自其他后端，不能用于当前复盘。")
            sync.state != "COMPLETE" -> FocusReviewState(message = if (!BuildConfig.FOCUS_SYNC_ENABLED)
                "专注同步未启用，本次暂不能读取后端摘要。" else when (sync.state) {
                "AUTH_REQUIRED" -> "同步需要后端认证，请先检查连接与密钥。"
                "PERMANENT_FAILURE" -> "本次同步失败，暂不能读取摘要。"
                else -> "正在等待本次专注同步完成，不会使用本地 ID 请求摘要。"
            })
            sync.localSessionId != localSessionId || sync.serverSessionId == null || sync.serverSessionId <= 0 ||
                sync.clientUpdatedAt != FocusSyncCodec.timestamp(row.session.updatedAt) ||
                runCatching { FocusSyncCodec.identity(sync.clientSessionId); FocusSyncCodec.millis(sync.clientUpdatedAt) }.isFailure ->
                FocusReviewState(message = "同步身份或版本不匹配，暂不能读取摘要。")
            else -> FocusReviewState(FocusReviewContext(sync.serverSessionId, sync.clientSessionId,
                sync.clientUpdatedAt), "本次复盘只读取已同步会话；无 RR 或质量不足时不生成 HRV、压力或医学结论。")
        }
    }.catch { emit(FocusReviewState(message = "本次同步状态暂不可读，请稍后重新进入。")) }
}
