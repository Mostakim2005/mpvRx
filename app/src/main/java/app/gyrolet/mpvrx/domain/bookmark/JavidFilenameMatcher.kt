/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.domain.bookmark

import app.gyrolet.mpvrx.repository.bookmark.JavidCatalogEntry
import java.util.Locale

/**
 * Pure JVM helper for extracting canonical JAVIDs (prioritizing `[VIDEO_ID]` filename tags)
 * and collapsing duplicate catalog entries that resolve to the same canonical code.
 */
object JavidFilenameMatcher {
  private val BRACKET_CONTENT_REGEX = Regex("""\[([^\[\]\r\n]+)]""")
  private val BRACKETED_CODE_REGEX =
    Regex("""^(?:\d{2,8}-[A-Za-z]{2,8}|\d{6}-\d{2,4}|[A-Za-z0-9]{2,10}-[A-Za-z0-9]{2,8}(?:-[A-Za-z0-9]{1,3})?)$""")
  private val NUMERIC_PREFIX_REGEX =
    Regex("""(?<![A-Za-z0-9])(\d{2,8})[-_]([A-Za-z]{2,8})(?![A-Za-z0-9])""")
  private val NUMERIC_PAIR_REGEX =
    Regex("""(?<![A-Za-z0-9])(\d{6})[-_](\d{2,4})(?![A-Za-z0-9])""")
  private val ISO_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

  /**
   * Extracts a canonical JAVID code from [fileName], giving priority to bracketed `[VIDEO_ID]`
   * tokens (`[ABCD-123]`, `[123-ABC]`, `[010123-123]`, `[FC2-PPV-XXXX]`, normalized to uppercase)
   * before falling back to [BookmarkMediaMatcher.extractJvidCode] and numeric-prefix formats.
   */
  fun extractBracketedOrCanonicalCode(fileName: String?): String? {
    val raw = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    for (match in BRACKET_CONTENT_REGEX.findAll(raw)) {
      val token = match.groupValues[1].trim()
      if (token.isEmpty() || ISO_DATE_REGEX.matches(token)) continue
      BookmarkMediaMatcher.extractJvidCode(token)?.let { return it.uppercase(Locale.ROOT) }
      NUMERIC_PREFIX_REGEX.find(token)?.let {
        return "${it.groupValues[1]}-${it.groupValues[2].uppercase(Locale.ROOT)}"
      }
      NUMERIC_PAIR_REGEX.find(token)?.let {
        return "${it.groupValues[1]}-${it.groupValues[2]}"
      }
      if (BRACKETED_CODE_REGEX.matches(token) && token.any { it.isDigit() }) {
        return token.uppercase(Locale.ROOT)
      }
    }
    return BookmarkMediaMatcher.extractJvidCode(raw)?.uppercase(Locale.ROOT)
      ?: NUMERIC_PREFIX_REGEX.find(raw)?.let {
        "${it.groupValues[1]}-${it.groupValues[2].uppercase(Locale.ROOT)}"
      }
      ?: NUMERIC_PAIR_REGEX.find(raw)?.let {
        "${it.groupValues[1]}-${it.groupValues[2]}"
      }
  }

  /**
   * Collapses duplicate [JavidCatalogEntry] rows sharing the same canonical JAVID code
   * (case-insensitive), preferring linked entries (`playableUri != null`), then bookmark count,
   * then recency, while merging bookmark counts, links, metadata, and tags.
   */
  fun deduplicateCatalogEntries(entries: List<JavidCatalogEntry>): List<JavidCatalogEntry> {
    if (entries.size <= 1) return entries
    val grouped = LinkedHashMap<String, MutableList<JavidCatalogEntry>>(entries.size)
    entries.forEach { entry ->
      val key =
        (
          extractBracketedOrCanonicalCode(entry.javidCode)
            ?: entry.javidCode.trim()
        ).uppercase(Locale.ROOT).ifEmpty { entry.groupKey }
      grouped.getOrPut(key) { mutableListOf() }.add(entry)
    }
    return grouped.entries.map { (normalizedCode, bucket) ->
      if (bucket.size == 1) {
        val single = bucket.first()
        val displayCode =
          extractBracketedOrCanonicalCode(single.javidCode) ?: single.javidCode.trim().uppercase(Locale.ROOT)
        if (displayCode.isNotEmpty() && displayCode != single.javidCode) {
          single.copy(javidCode = displayCode)
        } else {
          single
        }
      } else {
        val sortedBucket =
          bucket.sortedWith(
            compareByDescending<JavidCatalogEntry> { !it.playableUri.isNullOrBlank() }
              .thenByDescending { it.bookmarkCount }
              .thenByDescending { it.updatedAt },
          )
        val winner = sortedBucket.first()
        val canonicalCode =
          normalizedCode.takeIf { it.isNotBlank() && it != winner.groupKey } ?: winner.javidCode
        JavidCatalogEntry(
          groupKey = winner.groupKey,
          javidCode = canonicalCode,
          sourceLabel =
            winner.sourceLabel.takeIf { it.isNotBlank() }
              ?: sortedBucket.firstNotNullOfOrNull { it.sourceLabel.takeIf(String::isNotBlank) }.orEmpty(),
          sourceUrl =
            winner.sourceUrl?.takeIf { it.isNotBlank() }
              ?: sortedBucket.firstNotNullOfOrNull { it.sourceUrl?.takeIf(String::isNotBlank) },
          bookmarkCount = bucket.sumOf { it.bookmarkCount },
          playableUri =
            sortedBucket.firstNotNullOfOrNull { it.playableUri?.takeIf(String::isNotBlank) },
          mediaTitle =
            winner.mediaTitle?.takeIf { it.isNotBlank() }
              ?: sortedBucket.firstNotNullOfOrNull { it.mediaTitle?.takeIf(String::isNotBlank) },
          tags = bucket.flatMap { it.tags }.distinct().sorted().take(8),
          updatedAt = bucket.maxOf { it.updatedAt },
          aliasGroupKeys = bucket.map { it.groupKey }.distinct(),
        )
      }
    }.sortedWith(
      compareByDescending<JavidCatalogEntry> { it.updatedAt }
        .thenBy { it.javidCode },
    )
  }
}
