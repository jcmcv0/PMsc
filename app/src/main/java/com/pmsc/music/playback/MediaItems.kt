package com.pmsc.music.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.pmsc.music.data.db.TrackEntity
import java.io.File

/** Portada local (cover.jpg junto al archivo) si existe; si no, la URL remota. */
fun TrackEntity.artworkUri(): Uri? {
    localPath?.let { path ->
        val cover = File(File(path).parentFile, "cover.jpg")
        if (cover.exists()) return Uri.fromFile(cover)
    }
    return coverUrl?.let { Uri.parse(it) }
}

/**
 * Todas las canciones usan la URI pmsc://track/<id>; el [StreamResolver] decide al reproducir
 * si se lee el archivo local o el stream en línea.
 */
fun TrackEntity.toMediaItem(mediaId: String = id): MediaItem {
    val uri = StreamResolver.uriFor(id)
    return MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artists)
                .setAlbumTitle(albumTitle)
                .setAlbumArtist(primaryArtist)
                .setTrackNumber(trackNumber)
                .setDiscNumber(discNumber)
                .setDurationMs(durationMs.takeIf { it > 0 })
                .setArtworkUri(artworkUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
}

fun browsableItem(
    mediaId: String,
    title: String,
    subtitle: String? = null,
    artwork: String? = null,
    mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
): MediaItem = MediaItem.Builder()
    .setMediaId(mediaId)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setArtist(subtitle)
            .setArtworkUri(artwork?.let { Uri.parse(it) })
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .build()
    )
    .build()
