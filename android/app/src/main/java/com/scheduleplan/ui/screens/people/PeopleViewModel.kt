package com.scheduleplan.ui.screens.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ai.CharacterCardParser
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PeopleUiState(
    val loading: Boolean = false,
    val profile: UserProfileData = UserProfileData(),
    val profileDirty: Boolean = false,
    val persona: String = "",
    val personaDirty: Boolean = false,
    val notice: String? = null,
    val error: String? = null
)

/** 人物页只整理已有个性化、人设和角色卡能力，不改其缓存或离线写入语义。 */
@HiltViewModel
class PeopleViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(PeopleUiState())
    val uiState: StateFlow<PeopleUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching {
                repository.getUserProfile(allowFetch = false) to
                    repository.getPersona(allowFetch = false)
            }.onSuccess { (profile, persona) ->
                _uiState.update {
                    if (it.profileDirty || it.personaDirty) it else it.copy(
                        loading = false,
                        profile = profile,
                        persona = persona
                    )
                }
            }
            viewModelScope.launch { runCatching { repository.flushOfflineWrites() } }
            runCatching {
                repository.refreshUserProfile() to repository.refreshPersona()
            }.onSuccess { (profile, persona) ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        profile = if (it.profileDirty) it.profile else profile,
                        persona = if (it.personaDirty) it.persona else persona
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(loading = false, error = error.message) }
            }
        }
    }

    fun onNicknameChange(value: String) = updateProfile { it.copy(nickname = value) }
    fun onRelationshipChange(value: String) = updateProfile { it.copy(relationship = value) }
    fun onPreferencesChange(value: String) = updateProfile { it.copy(preferences = value) }
    fun onHabitsChange(value: String) = updateProfile { it.copy(habits = value) }
    fun onNotesChange(value: String) = updateProfile { it.copy(notes = value) }

    fun onPersonaChange(value: String) {
        _uiState.update { it.copy(persona = value, personaDirty = true, notice = null) }
    }

    fun saveProfile() {
        val profile = _uiState.value.profile
        viewModelScope.launch {
            runCatching { repository.updateUserProfile(profile) }
                .onSuccess {
                    _uiState.update {
                        it.copy(profileDirty = false, notice = "我的个性化已保存", error = null)
                    }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun savePersona() {
        val persona = _uiState.value.persona
        viewModelScope.launch {
            runCatching { repository.updatePersona(persona) }
                .onSuccess {
                    _uiState.update {
                        it.copy(personaDirty = false, notice = "她的人设已保存", error = null)
                    }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun importCharacterCard(fileName: String?, bytes: ByteArray) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val card = CharacterCardParser.parse(fileName, bytes)
                CharacterCardParser.mergeWithExisting(card, _uiState.value.persona) to card.name
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (persona, name) ->
                    _uiState.update {
                        it.copy(
                            persona = persona,
                            personaDirty = true,
                            notice = "已导入角色卡「$name」，请确认草稿后保存",
                            error = null
                        )
                    }
                }.onFailure { error ->
                    _uiState.update { it.copy(error = error.message ?: "角色卡解析失败") }
                }
            }
        }
    }

    private fun updateProfile(transform: (UserProfileData) -> UserProfileData) {
        _uiState.update {
            it.copy(profile = transform(it.profile), profileDirty = true, notice = null)
        }
    }
}
