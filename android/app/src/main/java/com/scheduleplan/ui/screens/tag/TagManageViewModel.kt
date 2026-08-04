package com.scheduleplan.ui.screens.tag

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.TagRepository
import com.scheduleplan.domain.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TagManageUiState(
    val tags: List<Tag> = emptyList(),
    val showEditor: Boolean = false,
    val editingTag: Tag? = null,
    val editorName: String = "",
    val editorColor: String = TagManageViewModel.DEFAULT_COLOR,
    val deleteTarget: Tag? = null,
    val error: String? = null
)

/** 莫兰迪标签色板：低饱和，与主题主色一致。 */
val MorandiTagColors = listOf(
    "#5B7B62", // 绿
    "#3E6374", // 蓝
    "#7C6E8E", // 紫
    "#8E6E6E", // 棕红
    "#A3855B", // 土黄
    "#5F7A8A", // 灰蓝
    "#7A8A6E", // 橄榄
    "#99686E"  // 玫瑰
)

@HiltViewModel
class TagManageViewModel @Inject constructor(
    private val tagRepository: TagRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TagManageUiState())
    val uiState: StateFlow<TagManageUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            tagRepository.getAllTags().collect { tags ->
                _uiState.value = _uiState.value.copy(tags = tags)
            }
        }
    }

    fun openCreate() {
        _uiState.value = _uiState.value.copy(
            showEditor = true,
            editingTag = null,
            editorName = "",
            editorColor = DEFAULT_COLOR,
            error = null
        )
    }

    fun openEdit(tag: Tag) {
        _uiState.value = _uiState.value.copy(
            showEditor = true,
            editingTag = tag,
            editorName = tag.name,
            editorColor = tag.color,
            error = null
        )
    }

    fun updateEditorName(name: String) {
        _uiState.value = _uiState.value.copy(editorName = name)
    }

    fun updateEditorColor(color: String) {
        _uiState.value = _uiState.value.copy(editorColor = color)
    }

    fun dismissEditor() {
        _uiState.value = _uiState.value.copy(
            showEditor = false,
            editingTag = null,
            error = null
        )
    }

    fun saveEditor() {
        val state = _uiState.value
        val name = state.editorName.trim()
        if (name.isBlank()) {
            _uiState.value = state.copy(error = "标签名称不能为空")
            return
        }
        // 本地重名校验（编辑时忽略自身），后端同样有唯一约束
        val duplicated = state.tags.any { it.name == name && it.id != state.editingTag?.id }
        if (duplicated) {
            _uiState.value = state.copy(error = "标签名称已存在")
            return
        }
        viewModelScope.launch {
            val editing = state.editingTag
            if (editing == null) {
                tagRepository.createTag(Tag(name = name, color = state.editorColor))
            } else {
                tagRepository.updateTag(editing.copy(name = name, color = state.editorColor))
            }
            dismissEditor()
        }
    }

    fun requestDelete(tag: Tag) {
        _uiState.value = _uiState.value.copy(deleteTarget = tag)
    }

    fun dismissDelete() {
        _uiState.value = _uiState.value.copy(deleteTarget = null)
    }

    fun confirmDelete() {
        val target = _uiState.value.deleteTarget ?: return
        viewModelScope.launch {
            tagRepository.deleteTag(target)
            dismissDelete()
        }
    }

    companion object {
        const val DEFAULT_COLOR = "#5B7B62"
    }
}
