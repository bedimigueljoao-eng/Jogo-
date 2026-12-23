package com.example.data

import android.content.Context

class ScoreRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getHighScore(): Int = prefs.getInt(KEY_HIGH_SCORE, 0)

    fun getBestWave(): Int = prefs.getInt(KEY_BEST_WAVE, 0)

    fun saveRunResult(score: Int, wave: Int): Boolean {
        val currentBest = getHighScore()
        val currentBestWave = getBestWave()
        val isNewRecord = score > currentBest
        prefs.edit().apply {
            if (isNewRecord) {
                putInt(KEY_HIGH_SCORE, score)
            }
            if (wave > currentBestWave) {
                putInt(KEY_BEST_WAVE, wave)
            }
            apply()
        }
        return isNewRecord
    }

    companion object {
        private const val PREFS_NAME = "drone_hunter_ar_prefs"
        private const val KEY_HIGH_SCORE = "high_score"
        private const val KEY_BEST_WAVE = "best_wave"
    }
}
