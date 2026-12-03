package com.jasondam.batterypowermonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.jasondam.batterypowermonitor.ui.BatteryMonitorViewModel
import com.jasondam.batterypowermonitor.ui.BatteryPowerMonitorApp
import com.jasondam.batterypowermonitor.ui.BatteryPowerMonitorTheme

// v3.9: Activity chỉ còn entry point + theme + tạo ViewModel.
// v3.10 (P2): Theme chuyển sang ui/Theme.kt hỗ trợ tự động Dark Mode theo hệ thống.

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application)
        )[BatteryMonitorViewModel::class.java]

        setContent {
            BatteryPowerMonitorTheme {
                BatteryPowerMonitorApp(viewModel)
            }
        }
    }
}
