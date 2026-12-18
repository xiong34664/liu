package com.randomphoto.app
import android.content.pm.ActivityInfo
import android.os.*
import androidx.activity.*
import androidx.activity.compose.setContent
import com.randomphoto.app.data.LiveCache
import com.randomphoto.app.ui.*
class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // MIUI 相册对旧照片的 MediaStore id 解析会回退到首张，只能传 file:// 路径；允许本 App 显式传给系统相册。
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        enableEdgeToEdge( statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK), )
        if (Build.VERSION.SDK_INT >= 34) {
            try { window.colorMode = ActivityInfo.COLOR_MODE_HDR } catch (_: Throwable) {}
        }
        setContent { RandomPhotoTheme { AppRoot(viewModel) } }
    }
    override fun onStop() {
        super.onStop()
        LiveCache.onAppBackground(applicationContext)
    }
}
