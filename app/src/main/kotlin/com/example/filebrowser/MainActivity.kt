package com.example.filebrowser

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.filebrowser.domain.model.*
import com.example.filebrowser.ui.AppViewModel
import com.example.filebrowser.ui.components.*
import com.example.filebrowser.ui.theme.FileBrowserTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val appViewModel: AppViewModel = viewModel(factory = AppViewModel.factory(application))
            val theme by appViewModel.theme.collectAsState()
            FileBrowserTheme(darkTheme = true, useOledTheme = !theme, useDynamicColor = theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppContent(appViewModel)
                }
            }
        }
    }
}

@Composable
private fun AppContent(appViewModel: AppViewModel) {
    val permissions by appViewModel.permissions.collectAsState()
    val context = LocalContext.current

    // Seed the gate from the actual OS permission state so an already-granted
    // MANAGE_EXTERNAL_STORAGE is not re-prompted on every launch.
    LaunchedEffect(Unit) {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        if (granted) appViewModel.setPermissions(true)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        appViewModel.setPermissions(granted)
    }

    if (!permissions) {
        PermissionGate(
            onGrant = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    permissionLauncher.launch(intent)
                } else {
                    appViewModel.setPermissions(true)
                }
            },
            onLimited = { appViewModel.setPermissions(true) }
        )
    } else {
        MainContent(appViewModel)
    }
}

@Composable
private fun MainContent(appViewModel: AppViewModel) {
    val activePane by appViewModel.activePane.collectAsState()
    val inspector by appViewModel.inspector.collectAsState()
    val viewer by appViewModel.viewer.collectAsState()
    val analyzer by appViewModel.analyzer.collectAsState()
    val opProgress by appViewModel.opProgress.collectAsState()
    val deleteConfirmVisible by appViewModel.deleteConfirmVisible.collectAsState()
    val renameDialogVisible by appViewModel.renameDialogVisible.collectAsState()
    val renameText by appViewModel.renameText.collectAsState()

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isDualPane = maxWidth >= 600.dp
            Row(modifier = Modifier.fillMaxSize()) {
                AppNavigationRail(
                    navItems = appViewModel.navItems,
                    activeNav = null,
                    onNavigate = { loc -> appViewModel.handleNavLocation(activePane, loc) }
                )
                if (isDualPane) {
                    PaneView(PaneId.A, appViewModel, Modifier.weight(1f))
                    Spacer(
                        Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                    PaneView(PaneId.B, appViewModel, Modifier.weight(1f))
                } else {
                    PaneView(activePane, appViewModel, Modifier.weight(1f))
                }
            }
        }

        if (inspector !is InspectorState.Idle) {
            InspectorView(
                state = inspector,
                onDismiss = { appViewModel.dismissInspector() },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        if (viewer !is ViewerState.Idle) {
            ViewerOverlay(viewer, appViewModel, Modifier.align(Alignment.Center))
        }

        analyzer?.let { state ->
            AnalyzerSheet(state, onDismiss = { appViewModel.dismissAnalyzer() })
        }

        opProgress?.let { progress ->
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(progress.status, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    if (deleteConfirmVisible) {
        AlertDialog(
            onDismissRequest = { appViewModel.cancelDelete() },
            title = { Text("Delete files?") },
            text = { Text("This action cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeDelete(activePane) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.cancelDelete() }) { Text("Cancel") }
            }
        )
    }

    if (renameDialogVisible) {
        AlertDialog(
            onDismissRequest = { appViewModel.dismissRename() },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { appViewModel.onRenameTextChange(it) },
                    label = { Text("New name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = { appViewModel.executeRename(renameText, activePane) }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { appViewModel.dismissRename() }) { Text("Cancel") }
            }
        )
    }
}