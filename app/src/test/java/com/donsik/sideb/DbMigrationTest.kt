package com.donsik.sideb

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.donsik.sideb.data.SideBDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0.4 — DB 스키마 1 → 2 마이그레이션 검증.
 *
 * 스킵·완청 칸을 더하면서 `fallbackToDestructiveMigration` 에 맡기면
 * 좋아요·플레이리스트·취향 가수가 통째로 날아갑니다.
 * ALTER TABLE 이 기존 곡·재생 수를 그대로 두고 두 칸만 더하는지 확인합니다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DbMigrationTest {

    @Test
    fun migrationAddsCountersWithoutLosingTracks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name("migration_test_${System.nanoTime()}.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // v1.0.3(스키마 1) tracks 테이블
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `tracks` (" +
                                "`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, " +
                                "`durationMs` INTEGER NOT NULL, `thumbnailUrl` TEXT NOT NULL, " +
                                "`playCount` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, " +
                                "`addedAt` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                        )
                        db.execSQL(
                            "INSERT INTO tracks VALUES " +
                                "('NnRjwEhFU70','밤편지','아이유',254000,'https://yt3.googleusercontent.com/a',7,100,100)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val db = helper.writableDatabase
        SideBDatabase.MIGRATION_1_2.migrate(db)

        db.query("SELECT title, artist, playCount, skipCount, completeCount FROM tracks").use { c ->
            assertEquals("기존 곡이 남아 있어야 합니다", 1, c.count)
            c.moveToFirst()
            assertEquals("밤편지", c.getString(0))
            assertEquals("아이유", c.getString(1))
            assertEquals("재생 수 보존", 7, c.getInt(2))
            assertEquals("새 칸은 기본 0", 0, c.getInt(3))
            assertEquals("새 칸은 기본 0", 0, c.getInt(4))
        }
        helper.close()
    }
}
