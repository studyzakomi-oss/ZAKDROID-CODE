package tech.zakomi.zakdroid.core.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [RecentWorkspaceEntity::class, OpenTabEntity::class, RecentRunEntity::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
    exportSchema = true,
)
abstract class ZakdroidDatabase : RoomDatabase() {
    abstract fun recentWorkspaceDao(): RecentWorkspaceDao
    abstract fun openTabDao(): OpenTabDao
    abstract fun recentRunDao(): RecentRunDao
}
