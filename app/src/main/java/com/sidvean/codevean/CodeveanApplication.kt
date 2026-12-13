package com.sidvean.codevean

import android.app.Application
import com.sidvean.codevean.core.di.AppContainer

/**
 * Application entry point owning the single-module manual DI container (AppContainer).
 */
class CodeveanApplication : Application() {

    lateinit var appContainer: AppContainer
        private set

    val isContainerInitialized: Boolean
        get() = ::appContainer.isInitialized

    override fun onCreate() {
        super.onCreate()
        appContainer = AppContainer(applicationContext)
        appContainer.startAutoCloudRunnerSync()
    }
}
