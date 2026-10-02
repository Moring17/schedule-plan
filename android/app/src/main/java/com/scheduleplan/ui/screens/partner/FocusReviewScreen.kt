package com.scheduleplan.ui.screens.partner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusReviewScreen(localSessionId: Long, onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text("复盘本次专注") }, navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        })
    }) { padding ->
        Box(Modifier.padding(padding)) { ChatScreen(reviewLocalSessionId = localSessionId) }
    }
}
