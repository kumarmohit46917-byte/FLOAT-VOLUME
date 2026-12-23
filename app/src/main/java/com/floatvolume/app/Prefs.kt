package com.floatvolume.app

import android.content.Context

object Prefs {
    private const val NAME = "float_volume_prefs"
    private const val KEY_SIZE_DP = "bubble_size_dp"
    private const val KEY_OPACITY = "bubble_opacity"

    fun getBubbleSizeDp(context: Context): Int =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).getInt(KEY_SIZE_DP, 40)

    fun setBubbleSizeDp(context: Context, dp: Int) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SIZE_DP, dp).apply()
    }

    fun getOpacity(context: Context): Float =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).getFloat(KEY_OPACITY, 0.85f)

    fun setOpacity(context: Context, alpha: Float) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_OPACITY, alpha.coerceIn(0.30f, 1.0f)).apply()
    }
}
