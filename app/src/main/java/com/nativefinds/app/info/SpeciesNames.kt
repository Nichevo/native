package com.nativefinds.app.info

import android.content.Context
import java.text.Normalizer

/**
 * Bundled name lists (assets/names): older scientific names with the ones iNaturalist uses now, and
 * Māori names for common species. The on-phone models still use many of the older names.
 */
object SpeciesNames {
    private class Lists(synonyms: List<String>, maori: List<String>) {
        /** Older name (lower case) to the current one, or to several where the species was split. */
        val current: Map<String, List<String>> = rows(synonyms)

        /** Current name (lower case) to its older ones. */
        val former: Map<String, List<String>> = synonyms.mapNotNull(::row)
            .flatMap { (old, names) -> names.map { it.lowercase() to old } }
            .groupBy({ it.first }, { it.second })

        /** Current name (as written) to its Māori names. */
        val maoriNames: Map<String, List<String>> = maori.mapNotNull(::row).toMap()
        val maoriByKey: Map<String, List<String>> = maoriNames.mapKeys { it.key.lowercase() }
        val maoriFolded: Map<String, List<String>> = maoriByKey.mapValues { (_, names) -> names.map(::fold) }

        private fun rows(lines: List<String>) = lines.mapNotNull(::row).associate { (name, others) -> name.lowercase() to others }

        private fun row(line: String): Pair<String, List<String>>? {
            if (line.isBlank() || line.startsWith("#")) return null
            val (name, others) = line.split(",", limit = 2).takeIf { it.size == 2 } ?: return null
            return name.trim() to others.split("/").map { it.trim() }
        }
    }

    @Volatile private var lists = Lists(emptyList(), emptyList())

    fun load(context: Context) {
        fun lines(file: String) = context.assets.open("names/$file").bufferedReader().use { it.readLines() }
        load(lines("synonyms.csv"), lines("maori.csv"))
    }

    internal fun load(synonyms: List<String>, maori: List<String>) { lists = Lists(synonyms, maori) }

    /** The names a species may go by now: several if it was split, none if [name] isn't an older name. */
    fun options(name: String): List<String> = lists.current[name.trim().lowercase()].orEmpty()

    /** The name used now. Unchanged when it's already current, unknown, or was split into several species. */
    fun current(name: String): String = options(name).singleOrNull() ?: name

    /** Older names for a species, for lists saved before it was renamed. */
    fun former(name: String): List<String> = lists.former[name.trim().lowercase()].orEmpty()

    fun maori(scientificName: String): List<String> = lists.maoriByKey[scientificName.trim().lowercase()].orEmpty()

    /** Every species with a bundled Māori name. */
    fun withMaoriNames(): Map<String, List<String>> = lists.maoriNames

    /**
     * What makes two names the same species: subspecies and older names count as the species, and a
     * hybrid keeps its marker ("Crocosmia × crocosmiiflora") so it isn't taken for its whole genus.
     */
    fun key(name: String): String {
        val words = name.trim().lowercase().replace("×", " x ").split(SPACES)
        val species = words.take(if (words.getOrNull(1) == "x") 3 else 2).joinToString(" ")
        return current(species).lowercase().replace("×", "x")
    }

    /**
     * The scientific name in an on-phone model's result, or null for "background" / "None". Each result
     * has a name and an id ("/m/03nrd74", "/g/11c5fzd0l_" or a bare number), and either can come first.
     */
    fun fromModel(label: String?, displayName: String?): String? {
        val parts = listOfNotNull(label, displayName).map { it.trim() }
        if (parts.any { it.equals("background", ignoreCase = true) || it.equals("none", ignoreCase = true) }) return null
        return parts.firstOrNull { it.isNotEmpty() && !isModelId(it) }
    }

    /** True for the ids the on-phone models use, which versions up to 0.1.53 saved in place of the name. */
    fun isModelId(name: String): Boolean = name.startsWith("/") || (name.isNotEmpty() && name.all { it.isDigit() })

    /** "Genus species subspecies" -> "Genus species"; anything else (hybrids, "var.", genus only) unchanged. */
    fun speciesOf(name: String): String {
        val parts = name.trim().split(SPACES)
        return if (parts.size == 3 && EPITHET.matches(parts[1]) && EPITHET.matches(parts[2])) {
            parts.take(2).joinToString(" ")
        } else {
            name.trim()
        }
    }

    /**
     * Whether two scientific names could be one species under an old and a new genus: the second word
     * stays, apart from an ending that agrees with the genus ("Blechnum fluviatile", "Cranfillia fluviatilis").
     */
    fun sameEpithet(a: String, b: String): Boolean {
        fun stem(name: String) = name.trim().lowercase().split(SPACES).drop(1).firstOrNull { it != "x" && it != "×" }?.replace(ENDING, "")
        val stem = stem(a) ?: return false
        return stem == stem(b)
    }

    /** Lower case without macrons or accents, so "tui" finds "tūī". */
    fun fold(text: String): String {
        val lower = text.trim().lowercase()
        if (lower.all { it.code < 128 }) return lower
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "")
    }

    /** Whether a species' scientific, common or Māori name contains [query], which must already be [fold]ed. */
    fun matches(query: String, scientificName: String?, commonName: String?): Boolean =
        query.isEmpty() ||
            (commonName != null && fold(commonName).contains(query)) ||
            (scientificName != null && (
                scientificName.lowercase().contains(query) ||
                    lists.maoriFolded[scientificName.lowercase()].orEmpty().any { it.contains(query) }
                ))

    private val SPACES = Regex("\\s+")
    private val EPITHET = Regex("[a-z][a-z-]+")
    private val MARKS = Regex("\\p{Mn}+")
    private val ENDING = Regex("(us|a|um|is|e|os|on|er|ra|rum|ior|ius|ii|i)$")
}
