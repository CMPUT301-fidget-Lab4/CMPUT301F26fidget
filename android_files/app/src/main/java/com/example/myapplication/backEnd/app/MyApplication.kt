package com.example.myapplication.app

import android.app.Application

/** Holds the process-wide Android application instance after startup. */
class MyApplication : Application() {

    /** Exposes the application instance to process-scoped consumers such as repositories. */
    companion object {
        /** Application context initialized by Android in [MyApplication.onCreate]. */
        lateinit var instance: MyApplication
            private set
    }

    /** Publishes this Application instance when Android starts the process. */
    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}
