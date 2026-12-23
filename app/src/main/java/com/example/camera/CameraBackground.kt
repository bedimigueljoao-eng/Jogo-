package com.example.camera

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.TextMuted

@Composable
fun CameraBackground(
    cameraGranted: Boolean,
    yawDeg: Float,
    pitchDeg: Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraAvailable by remember { mutableStateOf(true) }

    Box(modifier = modifier.fillMaxSize().background(AbyssBlack)) {
        if (cameraGranted && cameraAvailable) {
            val previewView = remember(context) {
                PreviewView(context).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            }

            DisposableEffect(lifecycleOwner, previewView) {
                val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                var cameraProvider: ProcessCameraProvider? = null
                val executor = ContextCompat.getMainExecutor(context)

                cameraProviderFuture.addListener({
                    try {
                        val provider = cameraProviderFuture.get()
                        cameraProvider = provider
                        val hasBackCamera = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                        val selector = when {
                            hasBackCamera -> CameraSelector.DEFAULT_BACK_CAMERA
                            provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                            else -> null
                        }

                        if (selector == null) {
                            cameraAvailable = false
                            return@addListener
                        }

                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                        provider.unbindAll()
                        provider.bindToLifecycle(lifecycleOwner, selector, preview)
                        cameraAvailable = true
                    } catch (e: Exception) {
                        Log.w("CameraBackground", "CameraX unavailable, switching to tactical grid", e)
                        cameraAvailable = false
                    }
                }, executor)

                onDispose {
                    try {
                        cameraProvider?.unbindAll()
                    } catch (e: Exception) {
                        Log.w("CameraBackground", "Error unbinding CameraX", e)
                    }
                }
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Sleek parallax tactical horizon grid when camera isn't available yet or on sensorless emulator
            TacticalHorizonFallback(yawDeg = yawDeg, pitchDeg = pitchDeg)
            if (cameraGranted && !cameraAvailable) {
                Text(
                    text = stringResource(R.string.camera_fallback_notice),
                    color = TextMuted,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp, bottom = 20.dp),
                )
            }
        }
    }
}

@Composable
private fun TacticalHorizonFallback(
    yawDeg: Float,
    pitchDeg: Float,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF030811),
                    DeepNavy,
                    Color(0xFF0A1D2B),
                    Color(0xFF050E17),
                )
            )
        )

        val gridColor = NeonCyan.copy(alpha = 0.08f)
        val horizonColor = NeonCyan.copy(alpha = 0.22f)
        val horizonY = size.height * 0.52f + pitchDeg * (size.height / 75f) * 0.5f

        val spacing = 64.dp.toPx()
        val xShift = ((-yawDeg * 8f) % spacing + spacing) % spacing

        // Vertical world lines
        var x = xShift - spacing
        while (x < size.width + spacing) {
            drawLine(
                color = gridColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 1.dp.toPx(),
            )
            x += spacing
        }

        // Horizontal latitude lines
        var y = (horizonY % spacing + spacing) % spacing - spacing
        while (y < size.height + spacing) {
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
            )
            y += spacing
        }

        // Crisp tactical horizon line
        if (horizonY in -20f..(size.height + 20f)) {
            drawLine(
                color = horizonColor,
                start = Offset(0f, horizonY),
                end = Offset(size.width, horizonY),
                strokeWidth = 1.8.dp.toPx(),
            )
        }
    }
}
