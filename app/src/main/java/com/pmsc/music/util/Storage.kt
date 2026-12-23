package com.pmsc.music.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.pmsc.music.data.db.TrackEntity
import java.io.File

object Storage {

    /** Escribir en Music/PMsc requiere "acceso a todos los archivos" en Android 11+. */
    fun hasWriteAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun allFilesAccessIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        } else null

    /** Convierte la carpeta elegida con el selector del sistema (SAF) en una ruta de archivo. */
    fun treeUriToPath(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val volume = docId.substringBefore(':')
        val relative = docId.substringAfter(':', "")
        val root = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/$volume"
        }
        return if (relative.isBlank()) root else "$root/$relative"
    }

    private val illegal = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    fun sanitize(name: String, fallback: String = "Desconocido"): String {
        val clean = name.replace(illegal, "_").replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ')
        return clean.take(120).ifBlank { fallback }
    }

    /** raíz/Artista/Álbum o Sencillo/NN - Título.ext */
    fun targetFile(root: String, track: TrackEntity, extension: String): File {
        val artistDir = sanitize(track.primaryArtist.ifBlank { track.artists }, "Artista desconocido")
        val albumDir = sanitize(track.albumTitle ?: track.title, "Sin álbum")
        val number = track.trackNumber?.let { n ->
            val prefix = if ((track.discNumber ?: 1) > 1) "${track.discNumber}-" else ""
            prefix + n.toString().padStart(2, '0') + " - "
        }.orEmpty()
        val name = sanitize(number + track.title, "Pista") + "." + extension
        return File(File(File(root, artistDir), albumDir), name)
    }
}
