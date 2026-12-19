package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

internal val migration1To2 =
    object : Migration(1, 2) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL(
                """CREATE TABLE IF NOT EXISTS `RepositoryKnownDeviceEntity` (`id` TEXT NOT NULL, `friendlyName` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))""",
            )
        }
    }

expect fun createDatabaseBuilder(path: Path): RoomDatabase.Builder<ArchiveDatabase>

fun createIndexDatabase(
    path: Path,
    coroutineContext: CoroutineContext = Dispatchers.IO,
): ArchiveDatabase =
    createDatabaseBuilder(path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(coroutineContext)
        .addMigrations(migration1To2)
        .build()
