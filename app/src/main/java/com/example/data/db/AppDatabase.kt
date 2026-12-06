package com.example.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import java.io.File

@Database(
    entities = [
        CollectionJobEntity::class,
        SubmittedUrlEntity::class,
        BusinessEntity::class,
        BusinessContactEntity::class,
        SocialProfileEntity::class,
        EmailValidationEntity::class,
        ExtractionLogEntity::class,
        ExportHistoryEntity::class,
        AppControlEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun jobQueueDao(): JobQueueDao
    abstract fun businessDao(): BusinessDao
    abstract fun emailValidationDao(): EmailValidationDao
    abstract fun logAndHistoryDao(): LogAndHistoryDao

    fun checkpointWal() {
        runCatching {
            openHelper.writableDatabase.query(SimpleSQLiteQuery("PRAGMA wal_checkpoint(TRUNCATE)")).use {
                it.moveToFirst()
            }
        }
    }

    companion object {
        const val DB_NAME = "b2b_collector_native.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDb(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDb(appContext: Context): AppDatabase {
            return Room.databaseBuilder(appContext, AppDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
        }

        fun databaseFile(context: Context): File = context.applicationContext.getDatabasePath(DB_NAME)

        fun verifyBackupFile(file: File): Boolean {
            if (!file.exists() || file.length() < 100) return false
            return runCatching {
                val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                db.use {
                    val tables = mutableSetOf<String>()
                    it.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                        while (c.moveToNext()) tables.add(c.getString(0))
                    }
                    "businesses" in tables && "collection_jobs" in tables
                }
            }.getOrDefault(false)
        }

        fun replaceWithBackup(context: Context, backupFile: File) {
            require(verifyBackupFile(backupFile)) {
                "Selected file is not a valid B2B Data Collector Pro backup."
            }
            synchronized(this) {
                INSTANCE?.close()
                INSTANCE = null
                val dbFile = databaseFile(context)
                File("${dbFile.absolutePath}-wal").delete()
                File("${dbFile.absolutePath}-shm").delete()
                dbFile.parentFile?.mkdirs()
                backupFile.copyTo(dbFile, overwrite = true)
                INSTANCE = buildDb(context.applicationContext)
            }
        }
    }
}
