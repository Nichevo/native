package com.nativefinds.app.info

import androidx.room.withTransaction
import com.nativefinds.app.data.AppDatabase
import com.nativefinds.app.data.RegionDao
import com.nativefinds.app.data.RegionPack
import com.nativefinds.app.data.RegionSpecies
import com.nativefinds.app.id.Candidate
import com.nativefinds.app.id.RegionMatch

/** A species in the pack, under its current name or, in a pack downloaded before it was renamed, an older one. */
suspend fun RegionDao.findByAnyName(placeId: Int, name: String): RegionSpecies? =
    findSpeciesOrSub(placeId, name) ?: SpeciesNames.former(name).firstNotNullOfOrNull { findSpeciesOrSub(placeId, it) }

class RegionPackRepository(private val db: AppDatabase, private val inat: INatClient) {
    val packs = db.regions().observePacks()

    suspend fun download(placeId: Int, name: String, onProgress: (Int, Int) -> Unit): Int {
        val species = inat.regionSpecies(placeId, onProgress = onProgress)
        if (species.isEmpty()) error("No species found for this place")
        db.withTransaction {
            db.regions().clearSpecies(placeId)
            db.regions().putSpecies(species)
            db.regions().putPack(RegionPack(placeId, name, System.currentTimeMillis(), species.size))
        }
        return species.size
    }

    suspend fun delete(placeId: Int) {
        db.withTransaction {
            db.regions().clearSpecies(placeId)
            db.regions().deletePack(placeId)
        }
    }

    suspend fun hasPack(placeId: Int) = db.regions().getPack(placeId) != null

    suspend fun find(placeId: Int, name: String): RegionSpecies? = db.regions().findByAnyName(placeId, name)

    suspend fun findTaxon(placeId: Int, taxonId: Long): RegionSpecies? = db.regions().findTaxon(placeId, taxonId)

    /** The name used now for [name]. For a species that was split, the one recorded in the region. */
    suspend fun currentName(name: String, placeId: Int): String {
        val options = SpeciesNames.options(name)
        if (options.size < 2) return options.firstOrNull() ?: name
        return options.firstOrNull { db.regions().findSpeciesOrSub(placeId, it) != null } ?: options.first()
    }

    /**
     * Marks each candidate as recorded / not recorded in the region and fills in local common names,
     * then puts recorded species first (keeping score order within each group).
     */
    suspend fun annotate(candidates: List<Candidate>, placeId: Int): List<Candidate> {
        if (!hasPack(placeId)) return candidates
        val annotated = candidates.map { c ->
            val hit = find(placeId, c.scientificName)
            when {
                hit != null -> c.copy(
                    regionMatch = RegionMatch.RECORDED,
                    commonName = hit.commonName ?: c.commonName,
                    establishment = hit.establishment ?: c.establishment,
                )
                // Genus-only labels: recorded if any species of that genus is.
                !c.scientificName.contains(' ') &&
                    db.regions().countGenus(placeId, c.scientificName) > 0 -> c.copy(regionMatch = RegionMatch.RECORDED)
                else -> c.copy(regionMatch = RegionMatch.NOT_RECORDED)
            }
        }
        return annotated.sortedWith(
            compareBy<Candidate> { if (it.regionMatch == RegionMatch.NOT_RECORDED) 1 else 0 }
                .thenByDescending { it.score },
        )
    }
}
