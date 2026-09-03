package com.scheduleplan.ui.screens.memories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ai.CharacterCardParser
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class MemoriesUiState(
    val loading: Boolean = false,
    val memories: List<MemoryItemDto> = emptyList(),
    val memoryInput: String = "",
    val persona: String = "",
    val personaDirty: Boolean = false,
    val profile: UserProfileData = UserProfileData(),
    val profileDirty: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class MemoriesViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemoriesUiState())
    val uiState: StateFlow<MemoriesUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            // 缓存必须先显示：离线补传会等待连接超时，不能挡住记忆页首屏。
            runCatching {
                val memories = repository.getMemories(allowFetch = false)
                val persona = repository.getPersona(allowFetch = false)
                val profile = repository.getUserProfile(allowFetch = false)
                Triple(memories, persona, profile)
            }.onSuccess { (memories, persona, profile) ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        memories = memories,
                        persona = persona,
                        personaDirty = false,
                        profile = profile,
                        profileDirty = false
                    )
                }
            }
            // 缓存上屏后再异步补传；网络不可达不影响本次读取。
            viewModelScope.launch { runCatching { repository.flushOfflineWrites() } }
            // 后台刷新：在线时更新为最新数据；离线时保留缓存展示
            runCatching {
                val memories = repository.refreshMemories()
                val persona = repository.refreshPersona()
                val profile = repository.refreshUserProfile()
                Triple(memories, persona, profile)
            }.onSuccess { (memories, persona, profile) ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        memories = memories,
                        persona = persona,
                        personaDirty = false,
                        profile = profile,
                        profileDirty = false,
                        error = null
                    )
                }
            }.onFailure { e ->
                _uiState.update { st ->
                    val hasCache = st.memories.isNotEmpty() || st.persona.isNotEmpty() ||
                        st.profile != UserProfileData()
                    st.copy(
                        loading = false,
                        error = if (hasCache) null else e.message
                    )
                }
            }
        }
    }

    fun onMemoryInputChange(text: String) {
        _uiState.update { it.copy(memoryInput = text) }
    }

    fun addMemory() {
        val text = _uiState.value.memoryInput.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.createMemory(text, 4)
            }.onSuccess { list ->
                _uiState.update { it.copy(memories = list, memoryInput = "") }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            runCatching {
                repository.deleteMemory(id)
            }.onSuccess { list ->
                _uiState.update { it.copy(memories = list) }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun onPersonaChange(text: String) {
        _uiState.update { it.copy(persona = text, personaDirty = true) }
    }

    /**
     * 导入 SillyTavern 角色卡：解析后填进人设编辑框（标脏不自动保存，
     * 用户可先润色再点「保存人设」走既有上传流程）。
     */
    fun importCharacterCard(fileName: String?, bytes: ByteArray) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val card = CharacterCardParser.parse(fileName, bytes)
                // 与当前人设融合：角色卡在前、原人设降级保留，冲突处用户润色后保存
                val text = CharacterCardParser.mergeWithExisting(card, _uiState.value.persona)
                text to card.name
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (text, name) ->
                    _uiState.update {
                        it.copy(
                            persona = text,
                            personaDirty = true,
                            error = "已导入角色卡「$name」并与原人设合并为草稿：请检查「关于用户与既定背景」段与角色设定有无冲突，润色后点保存人设"
                        )
                    }
                }.onFailure { e ->
                    _uiState.update { it.copy(error = e.message ?: "角色卡解析失败") }
                }
            }
        }
    }

    fun savePersona() {
        val content = _uiState.value.persona
        viewModelScope.launch {
            runCatching { repository.updatePersona(content) }
                .onSuccess { _uiState.update { it.copy(personaDirty = false) } }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun onNicknameChange(value: String) {
        _uiState.update {
            it.copy(profile = it.profile.copy(nickname = value), profileDirty = true)
        }
    }

    fun onRelationshipChange(value: String) {
        _uiState.update {
            it.copy(profile = it.profile.copy(relationship = value), profileDirty = true)
        }
    }

    fun onPreferencesChange(value: String) {
        _uiState.update {
            it.copy(profile = it.profile.copy(preferences = value), profileDirty = true)
        }
    }

    fun onHabitsChange(value: String) {
        _uiState.update {
            it.copy(profile = it.profile.copy(habits = value), profileDirty = true)
        }
    }

    fun onNotesChange(value: String) {
        _uiState.update {
            it.copy(profile = it.profile.copy(notes = value), profileDirty = true)
        }
    }

    fun saveUserProfile() {
        val profile = _uiState.value.profile
        viewModelScope.launch {
            runCatching { repository.updateUserProfile(profile) }
                .onSuccess { _uiState.update { it.copy(profileDirty = false) } }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }
}
