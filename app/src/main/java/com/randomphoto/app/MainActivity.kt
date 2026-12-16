package com.randomphoto.app

import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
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
        // MIUI 相册对旧照片的 MediaStore id 解析会回退到首张，只能传 file:// 路径；允许本 App 显式传给系统相册。
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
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
