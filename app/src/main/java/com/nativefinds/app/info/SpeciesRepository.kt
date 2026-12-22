package com.nativefinds.app.info

import androidx.room.withTransaction
import com.nativefinds.app.data.AppDatabase
import com.nativefinds.app.data.SpeciesInfo
import com.nativefinds.app.util.catching

/** Species info with a local cache, so pages work offline once seen. */
class SpeciesRepository(private val db: AppDatabase, private val inat: INatClient) {
    private val maxAgeMs = 30L * 24 * 60 * 60 * 1000

    suspend fun info(scientificName: String, placeId: Int, offline: Boolean): SpeciesInfo? {
        val cached = db.speciesInfo().get(scientificName)
        val fresh = cached != null && cached.placeId == placeId &&
            System.currentTimeMillis() - cached.fetchedAt < maxAgeMs
        if (fresh) return cached
        val fetched = if (offline) null else catching { inat.lookup(scientificName, placeId) }.getOrNull()
        if (fetched != null) {
            db.speciesInfo().put(fetched)
            return fetched
        }
        val fromPack = fromRegionPack(scientificName, placeId)
        // Info saved while in another region is still good, except for what depends on the region.
        return if (cached != null && cached.placeId != placeId) {
            cached.copy(
                placeId = placeId,
                commonName = fromPack?.commonName ?: cached.commonName,
                establishment = fromPack?.establishment,
                conservationStatus = null,
            )
        } else {
            cached ?: fromPack
        }
    }

    /** Fetches fresh info (ignoring the cache), for re-checking older finds. */
    suspend fun refresh(scientificName: String, placeId: Int): SpeciesInfo? =
        catching { inat.lookup(scientificName, placeId) }.getOrNull()?.also { db.speciesInfo().put(it) }

    /**
     * Brings every saved find's names, iNaturalist id and native status up to date. Each find keeps
     * its own species choice, date and place. Returns how many finds changed.
     */
    suspend fun refreshFinds(defaultPlaceId: Int, onProgress: (Int, Int) -> Unit): Int {
        val finds = db.finds().getAll().filter { it.scientificName != null }
        val byName = finds.groupBy { (it.scientificName!!.lowercase()) to (it.regionPlaceId ?: defaultPlaceId) }
        var done = 0
        var changed = 0
        for ((key, group) in byName) {
            val info = refresh(group.first().scientificName!!, key.second)
            if (info != null) {
                for (f in group) {
                    val updated = f.copy(
                        commonName = info.commonName ?: f.commonName,
                        taxonId = info.taxonId ?: f.taxonId,
                        establishment = info.establishment ?: f.establishment,
                    )
                    if (updated != f) { db.finds().update(updated); changed++ }
                }
            }
            done += group.size
            onProgress(done, finds.size)
            kotlinx.coroutines.delay(600) // be gentle with iNaturalist
        }
        return changed
    }

    /** Moves saved finds and bird counts from older scientific names to the ones used now, so they group together. */
    suspend fun updateOldNames() = db.withTransaction {
        repairModelIds()
        fun renamed(names: List<String>) = names.map { it to SpeciesNames.current(it) }.filter { (from, to) -> from != to }
        renamed(db.finds().speciesNames()).forEach { (from, to) -> db.finds().renameSpecies(from, to) }
        renamed(db.counts().speciesNames()).forEach { (from, to) -> db.counts().renameSpecies(from, to) }
    }

    /**
     * Versions up to 0.1.53 saved on-phone matches with the model's id as the scientific name and the
     * scientific name as the common one. Puts them right; names not in a region pack come with the next refresh.
     */
    private suspend fun repairModelIds() {
        db.finds().getAll().filter { f -> f.scientificName?.let(SpeciesNames::isModelId) == true }.forEach { f ->
            val name = SpeciesNames.fromModel(f.scientificName, f.commonName) ?: return@forEach
            val current = SpeciesNames.current(SpeciesNames.speciesOf(name))
            val known = f.regionPlaceId?.let { fromRegionPack(current, it) }
            db.finds().update(
                f.copy(
                    scientificName = current,
                    commonName = known?.commonName,
                    taxonId = f.taxonId ?: known?.taxonId,
                    establishment = f.establishment ?: known?.establishment,
                ),
            )
        }
    }

    /** Minimal info from a downloaded region pack (offline fallback). */
    private suspend fun fromRegionPack(name: String, placeId: Int): SpeciesInfo? {
        val rs = db.regions().findByAnyName(placeId, name) ?: return null
        return SpeciesInfo(
            scientificName = name,
            taxonId = rs.taxonId,
            commonName = rs.commonName,
            photoUrl = rs.photoUrl,
            wikipediaUrl = null,
            summary = null,
            establishment = rs.establishment,
            conservationStatus = null,
            placeId = placeId,
            iconicTaxon = rs.iconicTaxon,
            fetchedAt = 0,
            maoriName = SpeciesNames.maori(name).firstOrNull(),
        )
    }
}
