package dev.sevin.ctrl

import android.app.Application
import android.content.ComponentCallbacks2
import dev.sevin.ctrl.safety.CrashReporter

class CtrlApp : Application() {
    lateinit var runtime: CtrlRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashReporter.install(this)
        runtime = CtrlRuntime(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runtime.engines.onLowMemory(level)
        }
    }

    companion object {
        lateinit var instance: CtrlApp
            private set
    }
}
