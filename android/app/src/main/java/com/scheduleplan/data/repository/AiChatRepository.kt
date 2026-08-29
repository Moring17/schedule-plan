package com.scheduleplan.data.repository

import com.scheduleplan.data.local.dao.AiMessageDao
import com.scheduleplan.data.local.entity.AiMessageEntity
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.AiChatClient
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.remote.ChatTurn
import com.scheduleplan.data.remote.DirectChatClient
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiChatRepository @Inject constructor(
    private val aiMessageDao: AiMessageDao,
    private val aiApiService: AiApiService,
    private val aiChatClient: AiChatClient,
    private val directChatClient: DirectChatClient
) {

    companion object {
        const val SESSION_ID = "home"
    }

    fun observeMessages(sessionId: String = SESSION_ID): Flow<List<AiMessageEntity>> =
        aiMessageDao.observeMessages(sessionId)

    /** 网络优先：拉服务端历史替换本地缓存；离线时回退本地缓存。 */
    suspend fun loadRecent(sessionId: String = SESSION_ID, limit: Int = 50): List<AiMessageEntity> {
        return try {
            val resp = aiApiService.getHistory(sessionId, limit)
            val items = resp.body()?.data.orEmpty()
            aiMessageDao.clearSession(sessionId)
            items.forEach { item ->
                aiMessageDao.insert(
                    AiMessageEntity(
                        sessionId = sessionId,
                        role = item.role,
                        content = item.content,
                        thinking = item.thinking,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
            aiMessageDao.getRecent(sessionId, limit).reversed()
        } catch (e: Exception) {
            aiMessageDao.getRecent(sessionId, limit).reversed()
        }
    }

    suspend fun insertMessage(
        sessionId: String = SESSION_ID,
        role: String,
        content: String,
        thinking: String? = null
    ) {
        aiMessageDao.insert(
            AiMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                thinking = thinking
            )
        )
        aiMessageDao.trim()
    }

    fun sendMessage(sessionId: String = SESSION_ID, message: String): Flow<AiEvent> =
        aiChatClient.streamChat(sessionId, message)

    /** 离线直连：本地历史 + 瘦身 system prompt，直接调 DeepSeek。 */
    fun sendDirect(
        settings: AiDirectSettings,
        systemPrompt: String,
        history: List<ChatTurn>,
        message: String
    ): Flow<AiEvent> =
        directChatClient.streamChat(
            settings = settings,
            systemPrompt = systemPrompt,
            history = history,
            message = message
        )

    /** 直连请求用的最近历史（时间正序，不含刚发的这条）。 */
    suspend fun recentTurns(limit: Int = 20): List<ChatTurn> =
        aiMessageDao.getRecent(SESSION_ID, limit).reversed().map {
            ChatTurn(role = it.role, content = it.content)
        }
}
