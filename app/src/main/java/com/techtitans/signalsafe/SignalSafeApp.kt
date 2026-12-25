package com.techtitans.signalsafe

import android.app.Application
import android.util.Log

class SignalSafeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("SignalSafeApp", "Uncaught exception", throwable)
            getSharedPreferences("signalsafe_prefs", MODE_PRIVATE)
                .edit()
                .putString("last_crash", throwable.stackTraceToString().take(500))
                .apply()
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
