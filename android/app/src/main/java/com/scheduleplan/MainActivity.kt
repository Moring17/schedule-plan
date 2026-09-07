package com.scheduleplan

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.scheduleplan.data.notification.NotificationHelper
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.ui.navigation.NavGraph
import com.scheduleplan.ui.theme.SchedulePlanTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var aiFeaturesRepository: AiFeaturesRepository

    @Inject
    lateinit var themePreferences: ThemePreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        // 在系统启动画面期间先取得持久化主题，避免 Compose 首帧短暂绘制默认配色。
        val initialThemeSettings = runBlocking(Dispatchers.IO) {
            runCatching { themePreferences.settings.first() }
                .getOrDefault(ThemeSettings())
        }
        setContent {
            val themeSettings by themePreferences.settings
                .collectAsStateWithLifecycle(initialValue = initialThemeSettings)
            SchedulePlanTheme(settings = themeSettings) {
                val navController = rememberNavController()
                NavGraph(navController = navController)
                val reviewPrefs = remember {
                    getSharedPreferences("review_notice", MODE_PRIVATE)
                }
                var showReviewNotice by remember {
                    mutableStateOf(BuildConfig.REVIEW_BUILD && !reviewPrefs.getBoolean("shown", false))
                }
                if (showReviewNotice) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("体验测试版") },
                        text = {
                            Text(
                                "此版本不连接计划后端，数据只保存在本机。" +
                                    "AI 对话需要在模型页自行填写 API Key；启用后，聊天内容和相关本机上下文" +
                                    "会发送给所选模型供应商。卸载应用会删除本地数据。"
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                reviewPrefs.edit().putBoolean("shown", true).apply()
                                showReviewNotice = false
                            }) { Text("我知道了") }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        fetchNewAiNotifications()
    }

    /** 拉取服务端新通知并弹本地通知（按 id 去重；后端睡眠恢复后打开 App 即补收便条）。 */
    private fun fetchNewAiNotifications() {
        if (!BuildConfig.BACKEND_ENABLED) return
        val prefs = getSharedPreferences("ai_notifications", MODE_PRIVATE)
        val lastId = prefs.getLong("last_id", 0L)
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { aiFeaturesRepository.getNotifications(lastId) }
                    .getOrDefault(emptyList())
            }
            if (items.isEmpty()) return@launch
            items.forEach { item ->
                NotificationHelper.notifyAi(
                    this@MainActivity,
                    (item.id % Int.MAX_VALUE).toInt(),
                    item.title,
                    item.body
                )
            }
            prefs.edit().putLong("last_id", items.maxOf { it.id }).apply()
        }
    }

    /** Android 13+ 需要运行时申请通知权限，用于到点催办。 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION)
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATION = 1001
    }
}
