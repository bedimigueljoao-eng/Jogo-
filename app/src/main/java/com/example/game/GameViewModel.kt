package com.example.game

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.GameAudioAndHaptics
import com.example.data.ScoreRepository
import com.example.location.GpsLocationTracker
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
    private val gpsTracker = GpsLocationTracker(application)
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

    fun startSensorsAndGps() {
        orientationTracker.start()
        gpsTracker.start()
    }

    fun stopSensorsAndGps() {
        orientationTracker.stop()
        gpsTracker.stop()
    }

    fun setViewportSize(width: Float, height: Float) {
        engine.setViewportSize(width, height)
    }

    fun startGame() {
        engine.startNewGame(orientationTracker.getCurrentState(), gpsTracker.location.value)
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

    fun setMapExpanded(expanded: Boolean) {
        engine.setMapExpanded(expanded)
    }

    fun selectDeployType(selection: DeploySelection) {
        engine.selectDeployType(selection)
    }

    fun placeAtScreenPoint(screenX: Float, screenY: Float) {
        engine.placeAtScreenPoint(
            screenX = screenX,
            screenY = screenY,
            orientation = orientationTracker.getCurrentState(),
            geoFix = gpsTracker.location.value,
        )
    }

    fun expandFrontier() {
        engine.expandFrontier(orientationTracker.getCurrentState(), gpsTracker.location.value)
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
                val geoFix = gpsTracker.location.value
                _uiState.value = engine.step(dt, orientation, geoFix)

                delay(16L)
            }
        }
    }

    override fun onCleared() {
        orientationTracker.stop()
        gpsTracker.stop()
        super.onCleared()
    }
}
