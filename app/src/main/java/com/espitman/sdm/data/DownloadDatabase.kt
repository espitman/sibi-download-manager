package com.espitman.sdm.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class DownloadDatabase(
    context: Context,
    databaseName: String = DATABASE_NAME,
) : SQLiteOpenHelper(context.applicationContext, databaseName, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createVersionOne(db)
        migrateOneToTwo(db)
        migrateTwoToThree(db)
        migrateThreeToFour(db)
        migrateFourToFive(db)
        migrateFiveToSix(db)
        migrateSixToSeven(db)
        migrateSevenToEight(db)
        migrateEightToNine(db)
        migrateNineToTen(db)
        migrateTenToEleven(db)
        migrateElevenToTwelve(db)
        migrateTwelveToThirteen(db)
        migrateThirteenToFourteen(db)
        migrateFourteenToFifteen(db)
        migrateFifteenToSixteen(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        var version = oldVersion
        if (version == 1 && newVersion >= 2) {
            migrateOneToTwo(db)
            version = 2
        }
        if (version == 2 && newVersion >= 3) {
            migrateTwoToThree(db)
            version = 3
        }
        if (version == 3 && newVersion >= 4) {
            migrateThreeToFour(db)
            version = 4
        }
        if (version == 4 && newVersion >= 5) {
            migrateFourToFive(db)
            version = 5
        }
        if (version == 5 && newVersion >= 6) {
            migrateFiveToSix(db)
            version = 6
        }
        if (version == 6 && newVersion >= 7) {
            migrateSixToSeven(db)
            version = 7
        }
        if (version == 7 && newVersion >= 8) {
            migrateSevenToEight(db)
            version = 8
        }
        if (version == 8 && newVersion >= 9) {
            migrateEightToNine(db)
            version = 9
        }
        if (version == 9 && newVersion >= 10) {
            migrateNineToTen(db)
            version = 10
        }
        if (version == 10 && newVersion >= 11) {
            migrateTenToEleven(db)
            version = 11
        }
        if (version == 11 && newVersion >= 12) {
            migrateElevenToTwelve(db)
            version = 12
        }
        if (version == 12 && newVersion >= 13) {
            migrateTwelveToThirteen(db)
            version = 13
        }
        if (version == 13 && newVersion >= 14) {
            migrateThirteenToFourteen(db)
            version = 14
        }
        if (version == 14 && newVersion >= 15) {
            migrateFourteenToFifteen(db)
            version = 15
        }
        if (version == 15 && newVersion >= 16) {
            migrateFifteenToSixteen(db)
            version = 16
        }
        check(version == newVersion) { "Missing database migration from $version to $newVersion" }
    }

    companion object {
        const val DATABASE_NAME = "sdm-downloads.db"
        const val DATABASE_VERSION = 16

        internal fun migrateFifteenToSixteen(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE transfer_times (
                id TEXT PRIMARY KEY REFERENCES downloads(id) ON DELETE CASCADE,
                since INTEGER NOT NULL, queued INTEGER NOT NULL, connecting INTEGER NOT NULL,
                receiving INTEGER NOT NULL, copying INTEGER NOT NULL, retrying INTEGER NOT NULL,
                retries INTEGER NOT NULL)""")
        }

        internal fun migrateFourteenToFifteen(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN publication TEXT")
        }

        internal fun migrateThirteenToFourteen(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN source_key TEXT")
        }

        internal fun migrateTwelveToThirteen(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN destination_parent_document_uri TEXT")
        }

        internal fun migrateElevenToTwelve(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN failed_at INTEGER")
            db.execSQL("UPDATE downloads SET failed_at = updated_at WHERE state = 'FAILED'")
        }

        internal fun migrateTenToEleven(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN speed_limit_bytes_per_second INTEGER")
        }

        internal fun createVersionOne(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE downloads (
                    id TEXT NOT NULL PRIMARY KEY,
                    url TEXT NOT NULL,
                    file_name TEXT NOT NULL,
                    mime_type TEXT,
                    destination_path TEXT,
                    total_bytes INTEGER,
                    downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                    state TEXT NOT NULL,
                    error TEXT,
                    priority INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    started_at INTEGER,
                    completed_at INTEGER,
                    CHECK(downloaded_bytes >= 0),
                    CHECK(total_bytes IS NULL OR total_bytes >= downloaded_bytes)
                )
                """.trimIndent(),
            )
        }

        internal fun migrateOneToTwo(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX index_downloads_state ON downloads(state)")
            db.execSQL("CREATE INDEX index_downloads_priority ON downloads(priority DESC, sort_order ASC)")
        }

        internal fun migrateTwoToThree(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN etag TEXT")
            db.execSQL("ALTER TABLE downloads ADD COLUMN last_modified TEXT")
        }

        internal fun migrateThreeToFour(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE daily_transfer_totals (
                    day_key TEXT NOT NULL PRIMARY KEY,
                    transferred_bytes INTEGER NOT NULL DEFAULT 0,
                    CHECK(transferred_bytes >= 0)
                )
                """.trimIndent(),
            )
        }

        internal fun migrateFourToFive(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN accepts_ranges INTEGER")
        }

        internal fun migrateFiveToSix(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN reference_sha256 TEXT")
        }

        internal fun migrateSixToSeven(db: SQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE downloads ADD COLUMN automatic_retry_count INTEGER NOT NULL DEFAULT 0",
            )
        }

        internal fun migrateSevenToEight(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN destination_tree_uri TEXT")
            db.execSQL("ALTER TABLE downloads ADD COLUMN destination_display_label TEXT")
        }

        internal fun migrateEightToNine(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN pause_cause TEXT")
        }

        internal fun migrateNineToTen(db: SQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_kind TEXT")
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_start_epoch INTEGER")
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_end_epoch INTEGER")
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_start_minute INTEGER")
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_end_minute INTEGER")
            db.execSQL("ALTER TABLE downloads ADD COLUMN schedule_zone_id TEXT")
        }
    }
}
