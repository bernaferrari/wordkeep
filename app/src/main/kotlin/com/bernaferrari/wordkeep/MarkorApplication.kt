package com.bernaferrari.wordkeep

import android.app.Application
import com.bernaferrari.wordkeep.di.MarkorAppDiModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.annotation.KoinApplication
import org.koin.plugin.module.dsl.startKoin

@KoinApplication(modules = [MarkorAppDiModule::class])
class MarkorApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin<MarkorApplication> {
            androidContext(this@MarkorApplication)
        }
    }
}
