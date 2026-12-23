package app.gyrolet.mpvrx.domain.bookmark

import app.gyrolet.mpvrx.database.entities.BookmarkGroupEntity
import app.gyrolet.mpvrx.database.entities.PlaybackBookmarkEntity
import app.gyrolet.mpvrx.preferences.BookmarkSyncPreferences
import app.gyrolet.mpvrx.repository.bookmark.PcBookmarkSyncRepository
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UnifiedBookmarkSyncTest {
  @Test
  fun oshashMatchesKnownVectorAndRejectsTinyInputs() {
    val head = ByteArray(65_536) { 0 }
    val tail = ByteArray(65_536) { 0 }
    // First LE 64-bit word = 1, last LE 64-bit word = 2, size = 131072 (0x20000) -> 0x20003
    head[0] = 1
    tail[0] = 2
    assertEquals("0000000000020003", OshashCalculator.computeFromBytes(head, tail, 131_072L))
    assertNull(OshashCalculator.computeFromBytes(ByteArray(100), ByteArray(100), 100L))
  }

  @Test
  fun bookmarkPresetArchiveRoundTripsV2MetadataAndReadsLegacyV1() {
    val group =
      BookmarkGroupEntity(
        groupKey = "MIMK-266",
        presetCode = "MIMK-266",
        oshash = "deadbeefcafebabe",
        stemKey = "mimk-266",
        durationSec = 3600,
        width = 1920,
        height = 1080,
        fileSizeBytes = 1_500_000_000L,
        sourceLabel = "MIMK-266.mp4",
      )
    val bm =
      PlaybackBookmarkEntity(
        id = 11L,
        mediaId = "MIMK-266",
        positionMs = 95_000L,
        endPositionMs = 125_000L,
        primaryTag = "cowgirl",
        syncUuid = "uuid-sync-1",
        title = "Climax",
        createdAt = 1_700_000_000_000L,
      )
    val out = ByteArrayOutputStream()
    BookmarkPresetArchive.writeArchive(
      output = out,
      group = group,
      bookmarks = listOf(bm),
      tagsByBookmarkId = mapOf(11L to listOf("cowgirl", "paizuri")),
    )

    val tempDir = Files.createTempDirectory("mpvrx_preset_v2").toFile()
    try {
      val imported =
        BookmarkPresetArchive.readArchive(
          input = ByteArrayInputStream(out.toByteArray()),
          targetGroupKey = "MIMK-266",
          thumbnailOutputDir = tempDir,
        )
      assertEquals(2, imported.manifest.schemaVersion)
      assertEquals("deadbeefcafebabe", imported.manifest.oshash)
      assertEquals(1, imported.bookmarks.size)
      assertEquals(125_000L, imported.bookmarks[0].endPositionMs)
      assertEquals("cowgirl", imported.bookmarks[0].primaryTag)
      assertEquals("uuid-sync-1", imported.bookmarks[0].syncUuid)
      assertEquals(listOf("cowgirl", "paizuri"), imported.importedTagsByIndex[0])

      // Verify legacy v1 archive without v2 fields decodes safely
      val legacyJson =
        Json.encodeToString(
          BookmarkPresetManifest.serializer(),
          BookmarkPresetManifest(
            schemaVersion = 1,
            presetCode = "OLD-100",
            bookmarks = listOf(BookmarkPresetEntry(positionMs = 10_000L, title = "Intro")),
          ),
        )
      val legacyOut = ByteArrayOutputStream()
      ZipOutputStream(legacyOut).use { zip ->
        zip.putNextEntry(ZipEntry("preset.json"))
        zip.write(legacyJson.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
      val legacyImported =
        BookmarkPresetArchive.readArchive(
          input = ByteArrayInputStream(legacyOut.toByteArray()),
          targetGroupKey = "OLD-100",
          thumbnailOutputDir = tempDir,
        )
      assertEquals(1, legacyImported.bookmarks.size)
      assertNull(legacyImported.bookmarks[0].endPositionMs)
      assertTrue(legacyImported.importedTagsByIndex[0].isEmpty())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun syncHelpersNormalizeUrlsAndIsoTimestamps() {
    assertEquals("http://192.168.1.50:8000", BookmarkSyncPreferences.normalizeHubUrl(" 192.168.1.50:8000/ "))
    assertEquals("https://hub.local", BookmarkSyncPreferences.normalizeHubUrl("https://hub.local///"))
    val ms = PcBookmarkSyncRepository.parseIsoMillis("2026-11-25T12:00:00Z")
    assertTrue(ms > 0L)
    assertNotNull(PcBookmarkSyncRepository.formatIsoUtc(ms))
    assertEquals(0L, PcBookmarkSyncRepository.parseIsoMillis("invalid"))
  }

  @Test
  fun syncDiagnosticsExplainLoopbackAndTimeouts() {
    val loopbackErr =
      PcBookmarkSyncRepository.friendlyNetworkError(
        "http://127.0.0.1:8000",
        ConnectException("Failed to connect"),
      )
    assertTrue(loopbackErr.message.orEmpty().contains("phone", ignoreCase = true))

    val lanErr =
      PcBookmarkSyncRepository.friendlyNetworkError(
        "http://192.168.0.100:8000",
        ConnectException("Connection refused"),
      )
    assertTrue(lanErr.message.orEmpty().contains("192.168.0.100:8000"))

    val timeoutErr =
      PcBookmarkSyncRepository.friendlyNetworkError(
        "http://192.168.0.100:8000",
        SocketTimeoutException("timeout"),
      )
    assertTrue(timeoutErr.message.orEmpty().contains("Timed out", ignoreCase = true))

    val usbErr =
      PcBookmarkSyncRepository.friendlyNetworkError(
        "http://127.0.0.1:8000",
        ConnectException("Connection refused"),
        usbMode = true,
      )
    assertTrue(usbErr.message.orEmpty().contains("USB", ignoreCase = true))
  }

  @Test
  fun jvidExtractionHandlesExtraCharactersAndFc2() {
    assertEquals("MIMK-232", BookmarkMediaMatcher.extractJvidCode("[ThZu.Cc]_MIMK-232_Uncut_1080p.mp4"))
    assertEquals("MIMK-232", BookmarkMediaMatcher.extractJvidCode("mimk232c.mp4"))
    assertEquals("OKSN-191", BookmarkMediaMatcher.extractJvidCode("[4K] oksn191 - Title [HardSub].mkv"))
    assertEquals("FC2-PPV-1234567", BookmarkMediaMatcher.extractJvidCode("FC2_PPV_1234567_raw.mp4"))
    assertNull(BookmarkMediaMatcher.extractJvidCode("Inception.2010.1080p.x264.mp4"))
    assertEquals("ABC-123", BookmarkMediaMatcher.normalizePresetCode("  [4K] abc123 final cut  "))
    assertEquals("Unformatted Clip", BookmarkMediaMatcher.normalizePresetCode("  Unformatted   Clip  "))
  }

  @Test
  fun presetArchiveReadsStandalonePresetAndStashMarkersJson() {
    val tempDir = Files.createTempDirectory("mpvrx_json_import").toFile()
    try {
      val presetJson =
        """
        {
          "schemaVersion": 2,
          "presetCode": "_json-900_",
          "bookmarks": [
            {
              "positionMs": 45000,
              "endPositionMs": 60000,
              "title": "Peak",
              "primaryTag": "cowgirl",
              "tags": ["cowgirl", "pov"]
            }
          ]
        }
        """.trimIndent()
      val presetRes =
        BookmarkPresetArchive.readArchive(
          input = ByteArrayInputStream(presetJson.toByteArray(Charsets.UTF_8)),
          targetGroupKey = "JSON-900",
          thumbnailOutputDir = tempDir,
        )
      assertEquals("JSON-900", presetRes.manifest.presetCode)
      assertEquals(1, presetRes.bookmarks.size)
      assertEquals(45_000L, presetRes.bookmarks[0].positionMs)
      assertEquals(listOf("cowgirl", "pov"), presetRes.importedTagsByIndex[0])

      val stashJson =
        """
        {
          "scene_markers": [
            {
              "title": "Finish",
              "seconds": 600.0,
              "end_seconds": 630.0,
              "primary_tag": { "name": "cumshot" },
              "tags": [{ "name": "pov" }],
              "scene": { "code": "_CONV-042_", "title": "CONV-042 Sample" }
            }
          ]
        }
        """.trimIndent()
      val stashRes =
        BookmarkPresetArchive.readArchive(
          input = ByteArrayInputStream(stashJson.toByteArray(Charsets.UTF_8)),
          targetGroupKey = "CONV-042",
          thumbnailOutputDir = tempDir,
        )
      assertEquals("CONV-042", stashRes.manifest.presetCode)
      assertEquals(1, stashRes.bookmarks.size)
      assertEquals(600_000L, stashRes.bookmarks[0].positionMs)
      assertEquals(630_000L, stashRes.bookmarks[0].endPositionMs)
      assertEquals(listOf("cumshot", "pov"), stashRes.importedTagsByIndex[0])
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun syncGroupDtoPreservesSourceUrlField() {
    val dto =
      app.gyrolet.mpvrx.repository.bookmark.SyncGroupDto(
        groupKey = "URL-999",
        code = "URL-999",
        sourceUrl = "https://portal.example.invalid/watch/url-999",
      )
    val encoded = Json.encodeToString(app.gyrolet.mpvrx.repository.bookmark.SyncGroupDto.serializer(), dto)
    assertTrue(encoded.contains("\"source_url\":\"https://portal.example.invalid/watch/url-999\""))
    val decoded = Json.decodeFromString(app.gyrolet.mpvrx.repository.bookmark.SyncGroupDto.serializer(), encoded)
    assertEquals("https://portal.example.invalid/watch/url-999", decoded.sourceUrl)
  }

  @Test
  fun consolidateDuplicateJvidGroupsCollapsesVariantsIntoSingleCanonicalEntity() {
    val gPhone =
      app.gyrolet.mpvrx.database.entities.BookmarkGroupEntity(
        groupKey = "file:///storage/emulated/0/Movies/abc 123_cut.mp4",
        presetCode = "abc 123",
        sourceLabel = "abc 123_cut.mp4",
        updatedAt = 200L,
      )
    val gCanonical =
      app.gyrolet.mpvrx.database.entities.BookmarkGroupEntity(
        groupKey = "ABC-123",
        presetCode = "ABC-123",
        oshash = "0011223344556677",
        sourceLabel = "ABC-123",
        sourceUrl = "https://portal.example.invalid/watch/abc-123",
        updatedAt = 100L,
      )
    val plans =
      BookmarkGroupConsolidator.planDuplicateJvidConsolidation(
        groups = listOf(gPhone, gCanonical),
        countsByKey = mapOf(gPhone.groupKey to 3, gCanonical.groupKey to 2),
      )
    assertEquals(1, plans.size)
    assertEquals("ABC-123", plans[0].canonicalCode)
    assertEquals("ABC-123", plans[0].winnerGroup.groupKey)
    assertEquals(listOf(gPhone.groupKey), plans[0].losingGroupKeys)
    assertEquals("https://portal.example.invalid/watch/abc-123", plans[0].winnerGroup.sourceUrl)
  }

  @Test
  fun rollingWindowTimestampMergeResolvesEarliestAverageAndWeightedAverageCleanly() {
    val bm1 =
      app.gyrolet.mpvrx.database.entities.PlaybackBookmarkEntity(
        id = 1L,
        mediaId = "ABC-123",
        positionMs = 100_000L,
        title = "Entrance",
        primaryTag = "intro",
        syncUuid = "u1",
      )
    val bm2 =
      app.gyrolet.mpvrx.database.entities.PlaybackBookmarkEntity(
        id = 2L,
        mediaId = "ABC-123",
        positionMs = 104_000L,
        title = "Entrance Close",
        thumbnailPath = "/tmp/thumb2.dat",
        primaryTag = "smile",
        syncUuid = "u2",
      )
    val bm3 =
      app.gyrolet.mpvrx.database.entities.PlaybackBookmarkEntity(
        id = 3L,
        mediaId = "ABC-123",
        positionMs = 108_000L,
        title = "Bookmark",
        primaryTag = "hd",
        syncUuid = "u3",
      )
    val solo =
      app.gyrolet.mpvrx.database.entities.PlaybackBookmarkEntity(
        id = 4L,
        mediaId = "ABC-123",
        positionMs = 240_000L,
        title = "Solo",
        syncUuid = "u4",
      )

    val tags = mapOf(1L to listOf("intro"), 2L to listOf("smile", "hd"), 3L to listOf("hd"), 4L to listOf("solo"))
    val earliest =
      BookmarkGroupConsolidator.planRollingWindowTimestampMerges(
        listOf(bm1, bm2, bm3, solo),
        tagsByBookmarkId = tags,
        windowSec = 10.0,
        strategy = "earliest",
      )
    assertEquals(1, earliest.size)
    assertEquals(100_000L, earliest[0].targetPositionMs)
    assertEquals(2L, earliest[0].keeper.id)
    assertEquals(listOf(1L, 3L), earliest[0].losingBookmarks.map { it.id })
    assertEquals(listOf("intro", "smile", "hd"), earliest[0].mergedTags)

    val avg =
      BookmarkGroupConsolidator.planRollingWindowTimestampMerges(
        listOf(bm1, bm2, bm3),
        tagsByBookmarkId = tags,
        windowSec = 10.0,
        strategy = "average",
      )
    assertEquals(104_000L, avg[0].targetPositionMs)

    val wAvg =
      BookmarkGroupConsolidator.planRollingWindowTimestampMerges(
        listOf(bm1, bm2, bm3),
        tagsByBookmarkId = tags,
        windowSec = 10.0,
        strategy = "weighted_average",
      )
    assertTrue(wAvg[0].targetPositionMs in 100_000L..108_000L)
  }

  @Test
  fun syncProgressStateAndJavidCatalogEntryHoldSingleUrlAndCounts() {
    val progress =
      app.gyrolet.mpvrx.repository.bookmark.SyncProgressState(
        active = true,
        stageLabel = "Downloading thumbnails…",
        detail = "4 / 10",
        current = 4,
        total = 10,
        fraction = 0.72f,
      )
    assertTrue(progress.active)
    assertEquals(4, progress.current)
    assertEquals(10, progress.total)

    val entry =
      app.gyrolet.mpvrx.repository.bookmark.JavidCatalogEntry(
        groupKey = "MIMK-232",
        javidCode = "MIMK-232",
        sourceLabel = "mimk-232.mp4",
        sourceUrl = "https://missav.ws/en/mimk-232-uncensored-leak",
        bookmarkCount = 6,
        playableUri = null,
        mediaTitle = null,
        tags = listOf("kiss", "cowgirl"),
        updatedAt = 1_700_000_000_000L,
      )
    assertEquals("MIMK-232", entry.javidCode)
    assertEquals("https://missav.ws/en/mimk-232-uncensored-leak", entry.sourceUrl)
    assertNull(entry.playableUri)
  }

  @Test
  fun parseQrPayloadAcceptsUriAndJsonAndRejectsUnsafeInputs() {
    val uriParsed =
      PcBookmarkSyncRepository.parseQrPayload(
        "avm://sync?url=http%3A%2F%2F192.168.0.100%3A8000&token=abc-123_XYZ",
      )
    assertNotNull(uriParsed)
    assertEquals("http://192.168.0.100:8000", uriParsed!!.hubUrl)
    assertEquals("abc-123_XYZ", uriParsed.syncToken)

    val pairParsed =
      PcBookmarkSyncRepository.parseQrPayload(
        "avm://pair?hub_url=https%3A%2F%2Fhub.local%3A8443%2F&sync_token=tok99",
      )
    assertNotNull(pairParsed)
    assertEquals("https://hub.local:8443", pairParsed!!.hubUrl)
    assertEquals("tok99", pairParsed.syncToken)

    val jsonParsed =
      PcBookmarkSyncRepository.parseQrPayload(
        """{"url":"http://192.168.0.55:8000/","token":"json-tok"}""",
      )
    assertNotNull(jsonParsed)
    assertEquals("http://192.168.0.55:8000", jsonParsed!!.hubUrl)
    assertEquals("json-tok", jsonParsed.syncToken)

    assertNull(PcBookmarkSyncRepository.parseQrPayload("avm://sync?url=javascript%3Aalert(1)&token=x"))
    assertNull(PcBookmarkSyncRepository.parseQrPayload("avm://sync?url=http%3A%2F%2F192.168.0.100%3A8000"))
    assertNull(PcBookmarkSyncRepository.parseQrPayload("https://example.com"))
    assertNull(PcBookmarkSyncRepository.parseQrPayload(""))
  }

  @Test
  fun syncStatusResponseDecodesLegacyDriveMountedAndLocalStatus() {
    val lenientJson = Json { ignoreUnknownKeys = true }
    val legacy =
      lenientJson.decodeFromString<app.gyrolet.mpvrx.repository.bookmark.SyncStatusResponse>(
        """{"drive":{"mounted":true,"status_label":"Unlocked"},"stash":{"reachable":false,"marker_count":0}}""",
      )
    assertTrue(legacy.drive?.mounted == true)
    assertTrue(legacy.localStatus.vaultOpen || legacy.drive?.mounted == true)

    val modern =
      lenientJson.decodeFromString<app.gyrolet.mpvrx.repository.bookmark.SyncStatusResponse>(
        """{"success":true,"local_status":{"vault_open":true,"label":"Unlocked"},"drive":{"mounted":true}}""",
      )
    assertTrue(modern.localStatus.vaultOpen)
    assertTrue(modern.drive?.mounted == true)
  }

  @Test
  fun javidMatcherPrioritizesBracketedStandardAndNumericPrefixFormats() {
    assertEquals("ABCD-123", JavidFilenameMatcher.extractBracketedOrCanonicalCode("[2026-12-23] [ABCD-123] sample.mp4"))
    assertEquals("123-ABC", JavidFilenameMatcher.extractBracketedOrCanonicalCode("[123-ABC] other-999.mp4"))
    assertEquals("010123-123", JavidFilenameMatcher.extractBracketedOrCanonicalCode("[010123-123] studio.mp4"))
    assertEquals("FC2-PPV-1234567", JavidFilenameMatcher.extractBracketedOrCanonicalCode("[FC2-PPV-1234567] clip.mp4"))
  }
}
