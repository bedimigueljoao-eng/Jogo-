package com.example.game

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.GameAudioAndHaptics
import com.example.data.ScoreRepository
import com.example.sensor.OrientationTracker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class GameViewModel(application: Application) : AndroidViewModel(application) {

    private val scoreRepository = ScoreRepository(application)
    private val audioAndHaptics = GameAudioAndHaptics(application)
    private val orientationTracker = OrientationTracker(application)
    private val engine = GameEngine(scoreRepository, audioAndHaptics)

    private val _uiState = MutableStateFlow(
        GameUiState(
            highScore = scoreRepository.getHighScore(),
            bestWave = scoreRepository.getBestWave(),
        )
    )
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    init {
        startGameLoop()
    }

    fun startSensors() {
        orientationTracker.start()
    }

    fun stopSensors() {
        orientationTracker.stop()
    }

    fun recenterSensors() {
        orientationTracker.recenter()
    }

    fun applyManualPan(deltaYawDeg: Float, deltaPitchDeg: Float) {
        orientationTracker.applyManualDelta(deltaYawDeg, deltaPitchDeg)
    }

    fun setViewportSize(width: Float, height: Float) {
        engine.setViewportSize(width, height)
    }

    fun startGame() {
        engine.startNewGame(orientationTracker.getCurrentState())
    }

    fun returnToMenu() {
        engine.returnToMenu()
    }

    fun fire() {
        engine.fire(orientationTracker.getCurrentState())
    }

    fun reload() {
        engine.reload()
    }

    fun toggleDeployMode() {
        engine.toggleDeployMode()
    }

    fun selectDeployType(selection: DeploySelection) {
        engine.selectDeployType(selection)
    }

    fun placeAtScreenPoint(screenX: Float, screenY: Float) {
        engine.placeAtScreenPoint(screenX, screenY, orientationTracker.getCurrentState())
    }

    fun expandFrontier() {
        engine.expandFrontier(orientationTracker.getCurrentState())
    }

    fun toggleSound() {
        engine.toggleSound()
    }

    private fun startGameLoop() {
        viewModelScope.launch {
            var lastTimeNs = System.nanoTime()
            while (isActive) {
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastTimeNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastTimeNs = nowNs

                val orientation = orientationTracker.getCurrentState()
                _uiState.value = engine.step(dt, orientation)

                // ~60 FPS tick loop decoupled from Activity
                delay(16L)
            }
        }
    }

    override fun onCleared() {
        orientationTracker.stop()
        super.onCleared()
    }
}
