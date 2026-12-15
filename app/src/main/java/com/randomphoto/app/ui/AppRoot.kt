package com.randomphoto.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private enum class AccessLevel { NONE, PARTIAL, FULL }

private sealed interface AppScreen {
    data object Home : AppScreen
    data object Groups : AppScreen
    data object GroupViewer : AppScreen
    data object Pending : AppScreen
    data object Settings : AppScreen
    data object Folders : AppScreen
    data object InfoSettings : AppScreen
    data object Privacy : AppScreen
    data object About : AppScreen
    data object Guide : AppScreen
}

@Composable
fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val settingsLoaded by vm.settingsLoaded.collectAsState()
    var access by remember { mutableStateOf(checkAccess(context)) }
    var hasLocation by remember { mutableStateOf(hasLocationPermission(context)) }
    var lastSyncAt by remember { mutableStateOf(0L) }

    fun syncFromPermission() {
        val newAccess = checkAccess(context)
        access = newAccess
        hasLocation = hasLocationPermission(context)
        val now = System.currentTimeMillis()
        if (newAccess != AccessLevel.NONE && now - lastSyncAt < 500L) return
        lastSyncAt = now
        if (newAccess == AccessLevel.NONE) {
            vm.onPermissionLost()
        } else {
            vm.onPermissionGranted(
                partialAccess = newAccess == AccessLevel.PARTIAL,
                hasLocationPermission = hasLocation,
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        syncFromPermission()
    }

    fun requestPermissions() {
        permissionLauncher.launch(requiredPermissions())
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncFromPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when {
        !settingsLoaded -> {
            Box(modifier = Modifier.fillMaxSize().background(AppColors.Background))
        }

        !settings.welcomeDone -> {
            WelcomeScreen(
                onContinue = {
                    vm.markWelcomeDone()
                    requestPermissions()
                },
                onSkip = {
                    vm.markWelcomeDone()
                },
            )
        }

        access == AccessLevel.NONE -> {
            DeniedScreen(
                onOpenSettings = {
                    try {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        context.startActivity(intent)
                    } catch (_: Exception) {
                    }
                },
                onRecheck = {
                    if (checkAccess(context) == AccessLevel.NONE) {
                        requestPermissions()
                    } else {
                        syncFromPermission()
                    }
                },
            )
        }

        else -> {
            val backStack = remember { mutableStateListOf<AppScreen>(AppScreen.Home) }
            fun push(screen: AppScreen) {
                backStack.add(screen)
            }
            fun pop() {
                if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            }
            val current = backStack.last()
            val showFirstGuide = current == AppScreen.Home && !settings.guideSeen

            when (current) {
                AppScreen.Home -> ViewerScreen(
                    vm = vm,
                    partialAccess = access == AccessLevel.PARTIAL,
                    onExpandPermission = { requestPermissions() },
                    onOpenGroups = { push(AppScreen.Groups) },
                    onOpenPending = { push(AppScreen.Pending) },
                    onOpenFolders = { push(AppScreen.Folders) },
                    onRecheck = { syncFromPermission() },
                    showGuide = showFirstGuide,
                    onGuideDismissed = { vm.markGuideSeen() },
                )

                AppScreen.Groups -> GroupsScreen(
                    vm = vm,
                    onBack = { pop() },
                    onOpenSettings = { push(AppScreen.Settings) },
                    onOpenGroup = { title, photoIds ->
                        vm.openGroup(title, photoIds)
                        push(AppScreen.GroupViewer)
                    },
                )

                AppScreen.GroupViewer -> ViewerScreen(
                    vm = vm,
                    partialAccess = access == AccessLevel.PARTIAL,
                    onExpandPermission = { requestPermissions() },
                    onOpenGroups = {},
                    onOpenPending = { push(AppScreen.Pending) },
                    onOpenFolders = { push(AppScreen.Folders) },
                    onRecheck = { syncFromPermission() },
                    showGuide = false,
                    onGuideDismissed = {},
                    inGroup = true,
                    onBackGroups = {
                        vm.closeGroup()
                        pop()
                    },
                )

                AppScreen.Pending -> PendingScreen(
                    vm = vm,
                    onBack = { pop() },
                    onContinueBrowse = {
                        vm.closeGroup()
                        backStack.clear()
                        backStack.add(AppScreen.Home)
                    },
                )

                AppScreen.Settings -> SettingsScreen(
                    vm = vm,
                    onBack = { pop() },
                    onOpenFolders = { push(AppScreen.Folders) },
                    onOpenInfo = { push(AppScreen.InfoSettings) },
                    onOpenGuide = { push(AppScreen.Guide) },
                    onOpenPrivacy = { push(AppScreen.Privacy) },
                    onOpenAbout = { push(AppScreen.About) },
                )

                AppScreen.Folders -> FoldersScreen(vm = vm, onBack = { pop() })
                AppScreen.InfoSettings -> InfoSettingsScreen(vm = vm, onBack = { pop() })
                AppScreen.Privacy -> PrivacyScreen(onBack = { pop() })
                AppScreen.About -> AboutScreen(onBack = { pop() })
                AppScreen.Guide -> GuideScreen(onDismiss = { pop() })
            }
        }
    }
}

private fun checkAccess(context: Context): AccessLevel {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            AccessLevel.FULL
        } else if (Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            AccessLevel.PARTIAL
        } else {
            AccessLevel.NONE
        }
    } else {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            AccessLevel.FULL
        } else {
            AccessLevel.NONE
        }
    }
}

private fun hasLocationPermission(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
}

private fun requiredPermissions(): Array<String> {
    val permissions = ArrayList<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
    } else {
        @Suppress("DEPRECATION")
        permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    if (Build.VERSION.SDK_INT >= 34) {
        permissions.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }
    permissions.add(Manifest.permission.ACCESS_MEDIA_LOCATION)
    return permissions.toTypedArray()
}
