package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.game.GameViewModel
import com.example.ui.screens.DroneHunterApp
import com.example.ui.screens.PermissionScreen
import com.example.ui.theme.DroneHunterTheme

class MainActivity : ComponentActivity() {

    private val gameViewModel: GameViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen awake during AR gameplay
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        setContent {
            DroneHunterTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val uiState by gameViewModel.uiState.collectAsStateWithLifecycle()

                var hasCameraPermission by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA,
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }
                var permissionDenied by remember { mutableStateOf(false) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    hasCameraPermission = granted
                    permissionDenied = !granted
                }

                // Re-check camera permission & manage sensor lifecycle on resume/pause
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA,
                                ) == PackageManager.PERMISSION_GRANTED
                                hasCameraPermission = granted
                                if (granted) {
                                    permissionDenied = false
                                }
                                gameViewModel.startSensors()
                            }
                            Lifecycle.Event.ON_PAUSE -> {
                                gameViewModel.stopSensors()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        gameViewModel.stopSensors()
                    }
                }

                // Request camera permission cleanly once on first launch if not granted
                LaunchedEffect(Unit) {
                    if (!hasCameraPermission) {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }

                if (hasCameraPermission) {
                    DroneHunterApp(
                        state = uiState,
                        cameraGranted = true,
                        onStartGame = gameViewModel::startGame,
                        onReturnToMenu = gameViewModel::returnToMenu,
                        onFire = gameViewModel::fire,
                        onReload = gameViewModel::reload,
                        onToggleDeployMode = gameViewModel::toggleDeployMode,
                        onSelectDeployType = gameViewModel::selectDeployType,
                        onPlaceAt = gameViewModel::placeAtScreenPoint,
                        onExpandFrontier = gameViewModel::expandFrontier,
                        onToggleSound = gameViewModel::toggleSound,
                        onRecenter = gameViewModel::recenterSensors,
                        onViewportChanged = gameViewModel::setViewportSize,
                        onManualPan = gameViewModel::applyManualPan,
                    )
                } else {
                    PermissionScreen(
                        wasDenied = permissionDenied,
                        onRequestPermission = {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenSettings = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null),
                            )
                            startActivity(intent)
                        },
                    )
                }
            }
        }
    }
}
