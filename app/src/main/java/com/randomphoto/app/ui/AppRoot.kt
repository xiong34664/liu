package com.randomphoto.app.ui
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private enum class AccessLevel { NONE, PARTIAL, FULL }
private enum class Screen { HOME, GROUP_VIEWER, PENDING, SETTINGS, GROUP_SIZE, FOLDERS, PRIVACY, ABOUT, GUIDE }
private enum class HomeMode { ROVING, GROUPS }
@Composable
fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val settingsLoaded by vm.settingsLoaded.collectAsState()
    var access by remember { mutableStateOf(checkAccess(context)) }
    var lastSyncAt by remember { mutableStateOf(0L) }
    fun syncFromPermission() {
        val newAccess = checkAccess(context)
        access = newAccess
        val now = System.currentTimeMillis()
        if (newAccess != AccessLevel.NONE && now - lastSyncAt < 500L) return
        lastSyncAt = now
        if (newAccess != AccessLevel.NONE) {
            vm.onPermissionGranted(hasLocationPermission(context))
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { syncFromPermission() }
    fun requestPermissions() = permissionLauncher.launch(requiredPermissions())
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) syncFromPermission() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    when {
        !settingsLoaded -> Box(modifier = Modifier.fillMaxSize().background(AppColors.Background))
        !settings.welcomeDone -> WelcomeScreen(
            onContinue = { vm.markWelcomeDone(); requestPermissions() },
            onSkip = { vm.markWelcomeDone() },
        )
        access == AccessLevel.NONE -> DeniedScreen(
            onOpenSettings = {
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } catch (_: Exception) {
                }
            },
            onRecheck = { if (checkAccess(context) == AccessLevel.NONE) requestPermissions() else syncFromPermission() },
        )
        else -> {
            val backStack = remember { mutableStateListOf(Screen.HOME) }
            var homeMode by remember { mutableStateOf(HomeMode.ROVING) }
            val groupsListState = rememberLazyListState()
            fun push(screen: Screen) { backStack.add(screen) }
            fun pop() { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
            val current = backStack.last()
            when (current) {
                Screen.HOME, Screen.GROUP_VIEWER -> {
                    val inGroup = current == Screen.GROUP_VIEWER
                    if (!inGroup && homeMode == HomeMode.GROUPS) {
                        GroupsScreen(
                            vm = vm,
                            listState = groupsListState,
                            onSelectRoving = { homeMode = HomeMode.ROVING },
                            onOpenSettings = { push(Screen.SETTINGS) },
                            onOpenPending = { push(Screen.PENDING) },
                            onOpenGroup = { title, photoIds -> vm.openGroup(title, photoIds); push(Screen.GROUP_VIEWER) },
                        )
                    } else {
                        ViewerScreen(
                            vm = vm,
                            partialAccess = access == AccessLevel.PARTIAL,
                            onExpandPermission = { requestPermissions() },
                            onOpenGroups = { homeMode = HomeMode.GROUPS },
                            onOpenPending = { push(Screen.PENDING) },
                            onOpenFolders = { push(Screen.FOLDERS) },
                            onOpenSettings = { push(Screen.SETTINGS) },
                            onRecheck = { syncFromPermission() },
                            showGuide = current == Screen.HOME && !settings.guideSeen,
                            onGuideDismissed = { vm.markGuideSeen() },
                            inGroup = inGroup,
                            onBackGroups = if (inGroup) {
                                { vm.closeGroup(); pop() }
                            } else null,
                        )
                    }
                }
                Screen.PENDING -> PendingScreen(
                    vm = vm,
                    onBack = { pop() },
                    onContinueBrowse = { vm.closeGroup(); homeMode = HomeMode.ROVING; backStack.clear(); backStack.add(Screen.HOME) },
                )
                Screen.SETTINGS -> SettingsScreen(
                    vm = vm,
                    onBack = { pop() },
                    onOpenGroupSize = { push(Screen.GROUP_SIZE) },
                    onOpenFolders = { push(Screen.FOLDERS) },
                    onOpenGuide = { push(Screen.GUIDE) },
                    onOpenPrivacy = { push(Screen.PRIVACY) },
                    onOpenAbout = { push(Screen.ABOUT) },
                )
                Screen.GROUP_SIZE -> GroupSizeScreen(vm = vm, onBack = { pop() })
                Screen.FOLDERS -> FoldersScreen(vm = vm, onBack = { pop() })
                Screen.PRIVACY -> PrivacyScreen(onBack = { pop() })
                Screen.ABOUT -> AboutScreen(onBack = { pop() })
                Screen.GUIDE -> GuideScreen(onDismiss = { pop() })
            }
        }
    }
}
private fun checkAccess(context: Context): AccessLevel {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        when {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED -> AccessLevel.FULL
            Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ) == PackageManager.PERMISSION_GRANTED -> AccessLevel.PARTIAL
            else -> AccessLevel.NONE
        }
    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
        AccessLevel.FULL
    } else AccessLevel.NONE
}
private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
private fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.READ_MEDIA_IMAGES)
    else @Suppress("DEPRECATION") add(Manifest.permission.READ_EXTERNAL_STORAGE)
    if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    add(Manifest.permission.ACCESS_MEDIA_LOCATION)
}.toTypedArray()
