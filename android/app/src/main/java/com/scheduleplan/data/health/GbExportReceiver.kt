package com.scheduleplan.data.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Gadgetbridge 导出成功广播：导出完成即自动重读数据库刷新健康快照。
 * 需要 GB 侧开启 Intent API（导出类目）。
 */
@AndroidEntryPoint
class GbExportReceiver : BroadcastReceiver() {

    @Inject
    lateinit var importer: GadgetbridgeImporter

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != GbIntents.ACTION_DATABASE_EXPORT_SUCCESS) return
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { importer.refresh() }
            } finally {
                result.finish()
            }
        }
    }
}
