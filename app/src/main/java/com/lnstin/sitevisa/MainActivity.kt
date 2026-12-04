package com.lnstin.sitevisa

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.lnstin.sitevisa.data.Repo
import com.lnstin.sitevisa.sync.SyncManager
import com.lnstin.sitevisa.ui.App
import com.lnstin.sitevisa.ui.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            AppTheme { App() }
        }
    }

    override fun onStart() {
        super.onStart()
        SyncManager.onAppForeground()
    }

    override fun onStop() {
        SyncManager.onAppBackground()
        super.onStop()
    }
}
