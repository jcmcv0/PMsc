package com.pmsc.music

import android.app.Application
import android.content.Context
import com.pmsc.music.data.CollectionEditor
import com.pmsc.music.data.CollectionLoader
import com.pmsc.music.data.MetadataEnricher
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.data.db.AppDatabase
import com.pmsc.music.data.remote.DeezerApi
import com.pmsc.music.data.remote.LrcLibApi
import com.pmsc.music.data.remote.SpotifyApi
import com.pmsc.music.data.remote.SpotifyWebScraper
import com.pmsc.music.data.settings.SettingsRepository
import com.pmsc.music.download.DownloadManager
import com.pmsc.music.engine.YtDlpEngine
import com.pmsc.music.export.Exporter
import com.pmsc.music.lyrics.LyricsRepository
import com.pmsc.music.playback.PlayerConnection
import com.pmsc.music.playback.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class PMscApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Dependencias de la app (inyección manual, sin framework). */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val db = AppDatabase.create(context)
    val settings = SettingsRepository(context)
    val repository = MusicRepository(db)

    val deezer = DeezerApi(http)
    val spotify = SpotifyApi(http, settings, SpotifyWebScraper(context))
    val lrclib = LrcLibApi(http)

    val engine = YtDlpEngine(context, appScope)
    val loader = CollectionLoader(deezer, spotify, engine)
    val enricher = MetadataEnricher(deezer, repository)
    val editor = CollectionEditor(deezer)
    val lyrics = LyricsRepository(db.lyricsDao(), lrclib)
    val streamResolver = StreamResolver(repository, engine)
    val downloads = DownloadManager(context, repository, db.downloadDao(), engine, enricher, lyrics, settings, http)
    val exporter = Exporter(context, repository, settings)
    val player = PlayerConnection(context, appScope, repository)
}
