package com.nativefinds.app.info

import com.nativefinds.app.data.AppDatabase
import com.nativefinds.app.data.Regions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A species found by name. */
data class SpeciesHit(
    val scientificName: String,
    val commonName: String?,
    val maoriName: String?,
    val photoUrl: String?,
    val establishment: String?,
)

/** Finds species by common, Māori or scientific name: in the region pack on the phone, and on iNaturalist. */
class SpeciesSearch(private val db: AppDatabase, private val inat: INatClient) {
    private class Entry(val hit: SpeciesHit, val names: List<String>, val observations: Int)

    private data class Source(val placeId: Int, val downloadedAt: Long?)

    private val lock = Mutex()
    private var loaded: Pair<Source, List<Entry>>? = null

    suspend fun onPhone(text: String, placeId: Int, max: Int = 8): List<SpeciesHit> = withContext(Dispatchers.Default) {
        val q = SpeciesNames.fold(text)
        if (q.length < 2) return@withContext emptyList()
        entries(placeId)
            .mapNotNull { e -> e.names.mapNotNull { rank(it, q) }.minOrNull()?.let { it to e } }
            .sortedWith(compareBy<Pair<Int, Entry>> { it.first }.thenByDescending { it.second.observations })
            .take(max)
            .map { it.second.hit }
    }

    suspend fun online(text: String, placeId: Int): List<SpeciesHit> = inat.search(text.trim(), placeId)

    private suspend fun entries(placeId: Int): List<Entry> = lock.withLock {
        val source = Source(placeId, db.regions().getPack(placeId)?.downloadedAt)
        loaded?.takeIf { it.first == source }?.let { return it.second }
        val pack = db.regions().species(placeId).map { s ->
            entry(SpeciesHit(s.scientificName, s.commonName, null, s.photoUrl, s.establishment), s.observations)
        }
        // Without a pack, the common New Zealand species can still be found by their Māori names.
        val inPack = pack.mapTo(HashSet()) { SpeciesNames.key(it.hit.scientificName) }
        val bundled = if (placeId != Regions.NEW_ZEALAND.placeId) emptyList() else SpeciesNames.withMaoriNames().keys
            .filter { SpeciesNames.key(it) !in inPack }
            .map { entry(SpeciesHit(it, null, null, null, null), 0) }
        (pack + bundled).also { loaded = source to it }
    }

    private fun entry(hit: SpeciesHit, observations: Int): Entry {
        val now = SpeciesNames.current(hit.scientificName)
        val maori = SpeciesNames.maori(now)
        val names = listOfNotNull(hit.commonName, hit.scientificName, now) + maori + SpeciesNames.former(now)
        return Entry(
            hit.copy(scientificName = now, maoriName = maori.firstOrNull()),
            names.map(SpeciesNames::fold).distinct(),
            observations,
        )
    }

    companion object {
        /** How well a name matches: the whole name, its start, the start of a word, or anywhere. Null if it doesn't. */
        internal fun rank(name: String, query: String): Int? = when {
            name == query -> 0
            name.startsWith(query) -> 1
            name.contains(" $query") || name.contains("-$query") -> 2
            name.contains(query) -> 3
            else -> null
        }

        /** Adds what iNaturalist found to what the phone found, keeping the phone's order and details. */
        fun combine(onPhone: List<SpeciesHit>, online: List<SpeciesHit>, max: Int = 12): List<SpeciesHit> =
            (onPhone + online).distinctBy { it.scientificName.lowercase() }.take(max)
    }
}
