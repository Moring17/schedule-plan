package com.scheduleplan.ui.screens.people

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.shell.FullscreenScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun PeopleScreen(
    onBack: () -> Unit,
    viewModel: PeopleViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val cardPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull() ?: return@launch
            val fileName = context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            viewModel.importCharacterCard(fileName, bytes)
        }
    }

    FullscreenScaffold(title = "我们是谁", onBack = onBack) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "人物与关系",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "名字、关系和相处原则会回到每一次对话，只保留真正影响陪伴体验的资料。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PersonCardHeader(
                            role = "使用者",
                            title = "我的个性化",
                            description = "告诉她你是谁，以及你希望怎样被理解"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                        ProfileField(
                            label = "称呼",
                            helper = "希望她怎么叫你",
                            value = state.profile.nickname,
                            onValueChange = viewModel::onNicknameChange,
                            singleLine = true
                        )
                        ProfileField(
                            label = "关系",
                            helper = "她是你的谁",
                            value = state.profile.relationship,
                            onValueChange = viewModel::onRelationshipChange,
                            singleLine = true
                        )
                        ProfileField(
                            label = "偏好",
                            helper = "喜欢 / 不喜欢的互动方式",
                            value = state.profile.preferences,
                            onValueChange = viewModel::onPreferencesChange
                        )
                        ProfileField(
                            label = "习惯",
                            helper = "作息、日常与需要照顾的细节",
                            value = state.profile.habits,
                            onValueChange = viewModel::onHabitsChange
                        )
                        ProfileField(
                            label = "其他",
                            helper = "想让她知道的补充",
                            value = state.profile.notes,
                            onValueChange = viewModel::onNotesChange
                        )
                        Button(
                            onClick = viewModel::saveProfile,
                            enabled = state.profileDirty,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (state.profileDirty) "保存个性化" else "已保存") }
                    }
                }
            }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PersonCardHeader(
                            role = "陪伴者",
                            title = "她的人设",
                            description = "稳定性格、说话方式、关系边界与相处约定"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                        PageHint("保存后会进入对话上下文；导入角色卡只生成草稿，不会自动覆盖当前设定。")
                        OutlinedTextField(
                            value = state.persona,
                            onValueChange = viewModel::onPersonaChange,
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 7,
                            maxLines = 16,
                            placeholder = { Text("描述她的性格、说话方式、边界与相处约定…") }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    cardPicker.launch(arrayOf("image/png", "application/json"))
                                }
                            ) { Text("导入角色卡") }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = viewModel::savePersona,
                                enabled = state.personaDirty
                            ) { Text(if (state.personaDirty) "保存人设" else "已保存") }
                        }
                    }
                }
            }
            state.loading.let { loading ->
                if (loading) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) { CircularProgressIndicator() }
                    }
                }
            }
            state.notice?.let { notice ->
                item {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            state.error?.let { error ->
                item {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonCardHeader(role: String, title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    text = role,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.width(9.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun ProfileField(
    label: String,
    helper: String,
    value: String,
    onValueChange: (String) -> Unit,
    singleLine: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(
            text = helper,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 2,
            maxLines = if (singleLine) 1 else 5
        )
    }
}
