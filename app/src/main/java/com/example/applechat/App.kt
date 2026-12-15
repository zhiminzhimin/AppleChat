package com.example.applechat

import android.app.Application

/** 应用入口：启动时恢复外观模式（浅色/深色/跟随系统） */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeHelper.applyThemeMode(this)
    }
}
