package com.example.myapplication.app

import android.app.Application

/** Holds the process-wide Android application instance after startup. */
class MyApplication : Application() {

    // This allows other classes access to this Application object
    companion object {
        /** Application context initialized by Android in [MyApplication.onCreate]. */
        lateinit var instance: MyApplication
            private set
    }

    // This function allows access to application dependent process
    /** Publishes this Application instance when Android starts the process. */
    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}
