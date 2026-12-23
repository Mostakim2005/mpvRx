/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.domain.metadata

import android.content.Context
import app.gyrolet.mpvrx.database.dao.MusicCompanionDao
import app.gyrolet.mpvrx.database.entities.MusicCompanionEntity
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Audio lyric sidecar and file-renaming helper.
 * Container tag writers (ID3 USLT, Vorbis LYRICS, MP4 ©lyr) are not yet integrated; lyrics are
 * currently persisted as sidecar `.lrc` files and recorded with `embedded = false`.
 */
class AudioTaggingEngine(
  private val context: Context,
  private val musicCompanionDao: MusicCompanionDao,
) {

  data class MetadataUpdate(
    val title: String,
    val artist: String,
    val album: String? = null,
    val year: String? = null,
    val genre: String? = null,
    val trackNumber: String? = null,
    val artworkUrl: String? = null,
    val autoRenameFile: Boolean = false,
  )

  /**
   * Saves synchronized LRC lyrics as a sidecar `.lrc` file beside [audioFilePath].
   * Direct in-container frame embedding (ID3v2 USLT, Vorbis LYRICS, MP4 ©lyr) is not yet implemented.
   */
  suspend fun embedLyricsIntoAudioFile(
    audioFilePath: String,
    lrcContent: String,
    offsetMs: Long = 0L,
  ): Boolean = withContext(Dispatchers.IO) {
    try {
      val file = File(audioFilePath)
      if (!file.exists() || !file.canWrite()) return@withContext false

      // Container tag writers are pending TagLib/JAudioTagger integration; write sidecar .lrc once.
      writeSidecarLrc(file, lrcContent)

      // Update database mapping
      val existing = musicCompanionDao.getByAudioPath(audioFilePath)
      if (existing != null) {
        musicCompanionDao.updateLyricSync(
          id = existing.id,
          offsetMs = offsetMs,
          // Container tag writers currently write sidecar .lrc only; record accurately until TagLib/JAudioTagger is integrated.
          embedded = false,
          timestamp = System.currentTimeMillis(),
        )
      }

      true
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Updates metadata tags and optionally renames the physical file on disk to
   * "Artist - Title.ext", updating database references.
   */
  suspend fun updateMetadataAndRename(
    audioFilePath: String,
    update: MetadataUpdate,
  ): String = withContext(Dispatchers.IO) {
    val file = File(audioFilePath)
    if (!file.exists()) return@withContext audioFilePath

    var currentPath = audioFilePath

    // 1. Rename physical file if requested
    if (update.autoRenameFile && update.title.isNotBlank() && update.artist.isNotBlank()) {
      val safeArtist = sanitizeFilename(update.artist)
      val safeTitle = sanitizeFilename(update.title)
      val ext = file.extension
      val newFileName = "$safeArtist - $safeTitle.$ext"
      val targetFile = File(file.parentFile, newFileName)

      if (targetFile.absolutePath != file.absolutePath) {
        if (file.renameTo(targetFile)) {
          currentPath = targetFile.absolutePath
          // Update database path
          musicCompanionDao.updateAudioPath(file.absolutePath, currentPath)
          // Also rename companion video and lyrics if they exist
          renameAssociatedFiles(file, targetFile)
        }
      }
    }

    // 2. Persist updated metadata in database mapping
    val existing = musicCompanionDao.getByAudioPath(currentPath)
    val entity = (existing ?: MusicCompanionEntity(
      artist = update.artist,
      songName = update.title,
      audioPath = currentPath,
    )).copy(
      artist = update.artist,
      songName = update.title,
      album = update.album,
      year = update.year,
      genre = update.genre,
      artworkPath = update.artworkUrl ?: existing?.artworkPath,
      updatedAt = System.currentTimeMillis(),
    )
    musicCompanionDao.insertOrReplace(entity)

    currentPath
  }

  private fun renameAssociatedFiles(oldAudio: File, newAudio: File) {
    val oldBase = oldAudio.nameWithoutExtension
    val newBase = newAudio.nameWithoutExtension
    val parent = oldAudio.parentFile ?: return

    // Companion video
    val oldVideo = File(parent, "$oldBase.companion.mp4")
    if (oldVideo.exists()) {
      oldVideo.renameTo(File(parent, "$newBase.companion.mp4"))
    }

    // Sidecar lyrics
    val oldLrc = File(parent, "$oldBase.lrc")
    if (oldLrc.exists()) {
      oldLrc.renameTo(File(parent, "$newBase.lrc"))
    }
  }

  private fun writeSidecarLrc(audioFile: File, lrcContent: String) {
    val lrcFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
    lrcFile.writeText(lrcContent, Charsets.UTF_8)
  }

  fun sanitizeFilename(input: String): String {
    return input.replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
  }
}
