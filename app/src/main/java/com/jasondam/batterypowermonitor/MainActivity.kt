package com.jasondam.batterypowermonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModelProvider
import com.jasondam.batterypowermonitor.ui.BatteryMonitorViewModel
import com.jasondam.batterypowermonitor.ui.BatteryPowerMonitorApp

// v3.9: Activity chỉ còn entry point + theme + tạo ViewModel.
// Mọi state/action đi qua BatteryMonitorViewModel (MVVM); repo khởi tạo
// trong ViewModel.init (Room + DataStore + migration 1 lần).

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

@Composable
fun BatteryPowerMonitorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF0284C7),
            secondary = Color(0xFF16A34A),
            background = Color(0xFFF1F5F9),
            surface = Color.White,
            onBackground = Color(0xFF0F172A),
            onSurface = Color(0xFF0F172A)
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            content()
        }
    }
}
