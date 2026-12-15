package com.randomphoto.app

import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.randomphoto.app.ui.AppRoot
import com.randomphoto.app.ui.AppViewModel
import com.randomphoto.app.ui.RandomPhotoTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                window.colorMode = ActivityInfo.COLOR_MODE_HDR
            } catch (_: Throwable) {
            }
        }
        setContent {
            RandomPhotoTheme {
                AppRoot(viewModel)
            }
        }
    }
}
