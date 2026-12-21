package cord.kasane.ui.library

enum class LibrarySort(val label: String) { Added("Recently added"), NameAsc("Name A–Z"), NameDesc("Name Z–A") }

enum class LibraryLayout(val key: String) {
    List("list"), Grid("grid");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: List }
}

private fun fold(s: String): String =
    s.lowercase().map { c -> when (c) { 'é', 'è', 'ê', 'ë' -> 'e'; 'á', 'à', 'â', 'ä', 'ã', 'å' -> 'a'; 'í', 'ì', 'î', 'ï' -> 'i'; 'ó', 'ò', 'ô', 'ö', 'õ' -> 'o'; 'ú', 'ù', 'û', 'ü' -> 'u'; 'ñ' -> 'n'; 'ç' -> 'c'; else -> c } }.joinToString("")

/**
 * Filters by [query] (every word must occur in the title or subtitle, ignoring case and common accents) and sorts. The first
 * [pinned] items (for example the system "Liked songs" playlist) stay on top in their own order.
 */
fun <T> List<T>.arranged(query: String, sort: LibrarySort, title: (T) -> String, subtitle: (T) -> String = { "" }, pinned: Int = 0): List<T> {
    val head = take(pinned); val rest = drop(pinned)
    val terms = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val matched = if (terms.isEmpty()) rest else rest.filter { item ->
        val hay = fold(title(item) + " " + subtitle(item))
        terms.all { it in hay }
    }
    val ordered = when (sort) {
        LibrarySort.Added -> matched
        LibrarySort.NameAsc -> matched.sortedBy { fold(title(it)) }
        LibrarySort.NameDesc -> matched.sortedByDescending { fold(title(it)) }
    }
    return (if (terms.isEmpty()) head else head.filter { h -> terms.all { it in fold(title(h) + " " + subtitle(h)) } }) + ordered
}
