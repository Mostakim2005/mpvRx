/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.domain.bookmark

import app.gyrolet.mpvrx.repository.bookmark.JavidCatalogEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JavidFilenameMatcherTest {
  @Test
  fun extractBracketedOrCanonicalCodePrioritizesBracketedTokens() {
    assertEquals(
      "SSIS-001",
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("[ssis-001] Sample Title [1080p].mp4"),
    )
    assertEquals(
      "ABC-123",
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("[abc-123-c] Custom Cut.mkv"),
    )
    assertEquals(
      "998877-123",
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("[998877-123] Uncensored Cut.mkv"),
    )
    assertEquals(
      "IPX-998",
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("[2025-01-12] [IPX-998] Movie.mp4"),
    )
    assertEquals(
      "STARS-777",
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("stars-777_uncensored.mp4"),
    )
    assertNull(
      JavidFilenameMatcher.extractBracketedOrCanonicalCode("[2025-01-12] [1080p] holiday clip.mp4"),
    )
  }

  @Test
  fun deduplicateCatalogEntriesMergesLinkedWinnerAndMetadata() {
    val unlinkedOlder =
      JavidCatalogEntry(
        groupKey = "av_manager_ssis_001",
        javidCode = "ssis-001",
        sourceLabel = "",
        sourceUrl = "https://example.invalid/ssis-001",
        bookmarkCount = 4,
        playableUri = null,
        mediaTitle = null,
        tags = listOf("Solo", "Fav"),
        updatedAt = 100L,
      )
    val linkedNewer =
      JavidCatalogEntry(
        groupKey = "vault_hash_123",
        javidCode = "SSIS-001",
        sourceLabel = "SSIS-001",
        sourceUrl = null,
        bookmarkCount = 3,
        playableUri = "/storage/emulated/0/Movies/.mpvRx/.vault/media/ssis.mvx",
        mediaTitle = "[SSIS-001] Demo.mp4",
        tags = listOf("Fav", "Ending"),
        updatedAt = 200L,
      )
    val distinctOther =
      JavidCatalogEntry(
        groupKey = "vault_hash_999",
        javidCode = "abp-456",
        sourceLabel = "ABP-456",
        sourceUrl = null,
        bookmarkCount = 2,
        playableUri = null,
        mediaTitle = null,
        tags = emptyList(),
        updatedAt = 150L,
      )

    val result = JavidFilenameMatcher.deduplicateCatalogEntries(listOf(unlinkedOlder, linkedNewer, distinctOther))
    assertEquals(2, result.size)

    val first = result[0]
    assertEquals("SSIS-001", first.javidCode)
    assertEquals("vault_hash_123", first.groupKey)
    assertEquals(7, first.bookmarkCount)
    assertEquals("/storage/emulated/0/Movies/.mpvRx/.vault/media/ssis.mvx", first.playableUri)
    assertEquals("https://example.invalid/ssis-001", first.sourceUrl)
    assertEquals(listOf("Ending", "Fav", "Solo"), first.tags)
    assertEquals(200L, first.updatedAt)
    assertEquals(setOf("vault_hash_123", "av_manager_ssis_001"), first.allGroupKeys())

    val second = result[1]
    assertEquals("ABP-456", second.javidCode)
    assertEquals(setOf("vault_hash_999"), second.allGroupKeys())
  }
}
