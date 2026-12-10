package com.aidj.ytm.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        ListeningEventEntity::class,
        SavedStationEntity::class,
        SessionCooldownEntity::class,
        TasteSnapshotEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AiDjDatabase : RoomDatabase() {
    abstract fun listeningEventDao(): ListeningEventDao
    abstract fun savedStationDao(): SavedStationDao
    abstract fun sessionCooldownDao(): SessionCooldownDao
    abstract fun tasteSnapshotDao(): TasteSnapshotDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AiDjDatabase =
        Room.databaseBuilder(
            context,
            AiDjDatabase::class.java,
            "ai_dj_database.db",
        ).fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    fun provideListeningEventDao(db: AiDjDatabase): ListeningEventDao = db.listeningEventDao()

    @Provides
    fun provideSavedStationDao(db: AiDjDatabase): SavedStationDao = db.savedStationDao()

    @Provides
    fun provideSessionCooldownDao(db: AiDjDatabase): SessionCooldownDao = db.sessionCooldownDao()

    @Provides
    fun provideTasteSnapshotDao(db: AiDjDatabase): TasteSnapshotDao = db.tasteSnapshotDao()
}
