package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.example.data.AppPreferences
import com.example.data.B2BRepository
import com.example.data.db.AppDatabase

class AppContainer(appContext: Context) {
    val database: AppDatabase
        get() = AppDatabase.getInstance(context)

    private val context: Context = appContext.applicationContext
    val preferences: AppPreferences = AppPreferences(context)
    val repository: B2BRepository = B2BRepository(context)
}

class B2BCollectorApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_COLLECTION_JOBS,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_COLLECTION_JOBS = "b2b_collection_jobs"
    }
}
