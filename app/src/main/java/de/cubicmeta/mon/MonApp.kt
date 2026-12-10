package de.cubicmeta.mon

import android.app.Application
import android.content.Context

class MonApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.container: AppContainer
    get() = (applicationContext as MonApp).container
