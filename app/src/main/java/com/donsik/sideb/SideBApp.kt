package com.donsik.sideb

import android.app.Application
import com.donsik.sideb.data.LibraryCleaner
import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.SideBDatabase
import com.donsik.sideb.net.AppleMusicFeed
import com.donsik.sideb.net.GeminiClient
import com.donsik.sideb.net.YouTubeClient
import com.donsik.sideb.rec.HomeRepository
import com.donsik.sideb.rec.Recommender

class SideBApp : Application() {

    lateinit var db: SideBDatabase
        private set
    lateinit var repo: MusicRepository
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var youtube: YouTubeClient
        private set
    lateinit var gemini: GeminiClient
        private set
    lateinit var apple: AppleMusicFeed
        private set
    lateinit var recommender: Recommender
        private set
    lateinit var home: HomeRepository
        private set
    lateinit var libraryCleaner: LibraryCleaner
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        db = SideBDatabase.build(this)
        repo = MusicRepository(db.dao())
        settings = SettingsStore(this)
        youtube = YouTubeClient()
        gemini = GeminiClient(settings)
        apple = AppleMusicFeed()
        recommender = Recommender(youtube, gemini, repo, settings, apple)
        home = HomeRepository(repo, recommender, apple, youtube)
        libraryCleaner = LibraryCleaner(repo) { query, limit -> youtube.search(query, limit) }
    }

    companion object {
        lateinit var instance: SideBApp
            private set
    }
}
