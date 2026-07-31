package com.scheduleplan

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.navigation.compose.rememberNavController
import com.scheduleplan.ui.navigation.NavGraph
import com.scheduleplan.ui.theme.SchedulePlanTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SchedulePlanTheme {
                val navController = rememberNavController()
                NavGraph(navController = navController)
            }
        }
    }
}
