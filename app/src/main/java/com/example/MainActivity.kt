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

    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

                val permissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                ) { results ->
                    val camOk = results[Manifest.permission.CAMERA] == true ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    hasCameraPermission = camOk
                    permissionDenied = !camOk
                    if (camOk) {
                        gameViewModel.startSensorsAndGps()
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                val camOk = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA,
                                ) == PackageManager.PERMISSION_GRANTED
                                hasCameraPermission = camOk
                                if (camOk) permissionDenied = false
                                gameViewModel.startSensorsAndGps()
                            }
                            Lifecycle.Event.ON_PAUSE -> {
                                gameViewModel.stopSensorsAndGps()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        gameViewModel.stopSensorsAndGps()
                    }
                }

                // Request Camera + Fine/Coarse Location together on launch
                LaunchedEffect(Unit) {
                    val missing = requiredPermissions.any { perm ->
                        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
                    }
                    if (missing) {
                        permissionsLauncher.launch(requiredPermissions)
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
                        onSetMapExpanded = gameViewModel::setMapExpanded,
                        onToggleSound = gameViewModel::toggleSound,
                        onViewportChanged = gameViewModel::setViewportSize,
                    )
                } else {
                    PermissionScreen(
                        wasDenied = permissionDenied,
                        onRequestPermission = {
                            permissionsLauncher.launch(requiredPermissions)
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
