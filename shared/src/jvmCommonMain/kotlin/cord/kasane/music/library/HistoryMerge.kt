package cord.kasane.music.library

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogShelf
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** One row of merged history: exactly one of [local] / [remote] is non-null. */
data class MergedHistoryEntry<L>(val local: L? = null, val remote: CatalogItem? = null)

/** A day section of merged history, newest first. */
data class MergedHistorySection<L>(val label: String, val entries: List<MergedHistoryEntry<L>>)

/**
 * Merges the client's own play log with the signed-in YouTube Music history feed.
 *
 * Priority contract (owner decision): **local plays are the primary source** — we know exactly
 * what this client played and when, while the remote feed is stale or foreign (other devices,
 * other clients, or missing entirely because Kasane does not report every listen upstream).
 * Remote entries only *supplement*: they fill in plays this client never saw (other devices,
 * pre-install listening) and never overwrite or hide a local row.
 *
 * Deduplication: YouTube day-groups its feed without timestamps, so the finest honest key is
 * (track id, calendar day). A remote song is dropped from a day when the local log already has
 * that track on the same day; remote repeats of one song within a single remote day collapse
 * to the first occurrence (they are indistinguishable from each other and almost always noise
 * next to the precise local rows).
 *
 * Day alignment: shelf titles arrive localized in the *account* language. Titles are resolved
 * to calendar days best-effort — "Today"/"Yesterday" (English and the device-locale labels this
 * client itself would generate) plus date parsing in the device and English locales. A shelf
 * whose title resolves to no day keeps YouTube's own title and is appended after the aligned
 * sections in its original relative order — chronology there is approximate by construction,
 * but no entry is ever lost.
 *
 * Offline/guest: with no remote shelves the result is exactly the local grouping, so the
 * offline path is unchanged.
 */
fun <L> mergeHistory(
    local: List<L>,
    remoteShelves: List<CatalogShelf>,
    playedAt: (L) -> Long,
    orderKey: (L) -> Comparable<*>,
    trackId: (L) -> String,
    now: Long = System.currentTimeMillis(),
    locale: Locale = Locale.getDefault(),
): List<MergedHistorySection<L>> {
    val today = startOfDayMs(now)
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
    fun label(day: Long) = when ((today - day) / DAY_MS) {
        0L -> "Today"
        1L -> "Yesterday"
        else -> dateFormat.format(Date(day))
    }

    val localByDay = local.groupBy { startOfDayMs(playedAt(it)) }
    val resolved = remoteShelves.filter { it.items.isNotEmpty() }
        .map { shelf -> resolveShelfDay(shelf.title, today, locale, ::label) to shelf }

    val remoteByDay = mutableMapOf<Long, MutableList<CatalogItem>>()
    val unaligned = mutableListOf<CatalogShelf>()
    for ((day, shelf) in resolved) {
        if (day != null) remoteByDay.getOrPut(day) { mutableListOf() }.addAll(shelf.items)
        else unaligned.add(shelf)
    }

    val sections = mutableListOf<MergedHistorySection<L>>()
    val allDays = (localByDay.keys + remoteByDay.keys).sortedDescending()
    for (day in allDays) {
        val entries = mutableListOf<MergedHistoryEntry<L>>()
        val localEntries = localByDay[day].orEmpty()
            .sortedWith(compareByDescending(playedAt).thenByDescending(orderKey))
        localEntries.mapTo(entries) { MergedHistoryEntry(local = it) }
        val localIds = localEntries.mapTo(HashSet()) { trackId(it) }
        val seenRemote = HashSet<String>()
        for (item in remoteByDay[day].orEmpty()) {
            if (item.id in localIds || !seenRemote.add(item.id)) continue
            entries.add(MergedHistoryEntry(remote = item))
        }
        if (entries.isNotEmpty()) sections.add(MergedHistorySection(label(day), entries))
    }
    for (shelf in unaligned) {
        sections.add(MergedHistorySection(shelf.title, shelf.items.map { MergedHistoryEntry(remote = it) }))
    }
    return sections
}

/** Filter visible history without changing the order of its days or entries. */
fun <L> List<MergedHistorySection<L>>.matchingHistory(
    query: String,
    localSearchText: (L) -> String,
): List<MergedHistorySection<L>> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (terms.isEmpty()) return this
    return mapNotNull { day ->
        val matching = day.entries.filter { entry ->
            val text = entry.local?.let(localSearchText) ?: entry.remote?.let { "${it.title} ${it.subtitle}" }.orEmpty()
            terms.all { term -> text.contains(term, ignoreCase = true) }
        }
        day.copy(entries = matching).takeIf { matching.isNotEmpty() }
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000

internal fun startOfDayMs(ms: Long): Long = java.util.Calendar.getInstance().apply {
    timeInMillis = ms
    set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

/** Best-effort calendar day for a YouTube-localized shelf title, null when nothing matches. */
private fun resolveShelfDay(title: String, today: Long, locale: Locale, label: (Long) -> String): Long? {
    val t = title.trim()
    if (t.equals("today", ignoreCase = true) || t.equals(label(today), ignoreCase = true)) return today
    val yesterday = today - DAY_MS
    if (t.equals("yesterday", ignoreCase = true) || t.equals(label(yesterday), ignoreCase = true)) return yesterday
    for (loc in listOf(locale, Locale.ENGLISH).distinct()) {
        for (style in listOf(DateFormat.LONG, DateFormat.MEDIUM, DateFormat.FULL)) {
            val parsed = runCatching {
                val fmt = DateFormat.getDateInstance(style, loc)
                fmt.isLenient = false
                fmt.parse(t)
            }.getOrNull() ?: continue
            var day = startOfDayMs(parsed.time)
            // Yearless dates parse into 1970 — pin them to the current year, rolling back a
            // year when that lands in the future.
            if (java.util.Calendar.getInstance().apply { timeInMillis = day }.get(java.util.Calendar.YEAR) == 1970) {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = day }
                val nowYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                cal.set(java.util.Calendar.YEAR, nowYear)
                day = startOfDayMs(cal.timeInMillis)
                if (day > today) {
                    cal.add(java.util.Calendar.YEAR, -1)
                    day = startOfDayMs(cal.timeInMillis)
                }
            }
            return day
        }
    }
    return null
}
