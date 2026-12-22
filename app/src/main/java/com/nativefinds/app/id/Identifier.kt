package com.nativefinds.app.id

import com.nativefinds.app.data.AppSettings
import com.nativefinds.app.info.RegionPackRepository
import com.nativefinds.app.info.SpeciesNames
import com.nativefinds.app.info.SpeciesRepository
import com.nativefinds.app.util.catching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Picks the right identifier for the category and settings:
 * - Plants: Pl@ntNet online, or the on-phone plant model when offline / no key / Pl@ntNet fails.
 * - Birds: the on-phone bird model.
 * - Anything else: no automatic ID (use the PC AI second opinion).
 * Results are annotated against the region pack if one is downloaded.
 */
class Identifier(
    private val plantNet: PlantNetClient,
    private val onDevice: OnDeviceClassifier,
    private val ollama: OllamaClient,
    private val regions: RegionPackRepository,
    private val species: SpeciesRepository,
    private val birdSong: com.nativefinds.app.audio.BirdSongClassifier,
) {
    data class Result(
        val candidates: List<Candidate>,
        val messages: List<String>,
        /** Each photo's own top matches, when photos were identified one by one and then combined. */
        val perPhoto: List<PhotoResult> = emptyList(),
        /** How the scores were worked out, in plain words. */
        val method: String? = null,
    )

    /** One photo of the find and what it shows (leaf, flower, bird...). */
    data class Photo(val path: String, val category: Category)

    /**
     * Identifies a find from all its photos. Plants go to Pl@ntNet together (it combines organs);
     * on-phone results from several photos are combined so agreeing photos raise the score.
     */
    suspend fun identify(photos: List<Photo>, settings: AppSettings): Result {
        val messages = mutableListOf<String>()
        if (photos.isEmpty()) return Result(emptyList(), messages)
        val main = photos.first().category
        val perPhoto = mutableListOf<PhotoResult>()
        var method: String? = null
        fun onDeviceMethod(model: String, n: Int) {
            method = if (n == 1) "On-phone $model model, from 1 photo."
            else "On-phone $model model run on each of the $n photos separately, then combined: " +
                "combined % = 1 − (1 − photo 1 %) × (1 − photo 2 %) × …, so photos that agree push the % up, " +
                "and a species only one photo sees keeps that photo's %."
        }
        val raw: List<Candidate> = when {
            main == Category.BIRD -> {
                onDeviceMethod("bird", photos.size)
                onDeviceCombined(photos, OnDeviceClassifier.Model.BIRDS, settings.regionPlaceId, messages, perPhoto)
            }

            main == Category.INSECT -> {
                val insectPhotos = photos.filter { it.category == Category.INSECT }
                onDeviceMethod("insect", insectPhotos.size)
                onDeviceCombined(insectPhotos, OnDeviceClassifier.Model.INSECTS, settings.regionPlaceId, messages, perPhoto)
            }

            main == Category.LIZARD -> {
                messages += "There's no free on-phone lizard model yet. Tap Ask my PC, or pick from the region's lizards by hand."
                emptyList()
            }

            main.isPlant -> {
                val plantPhotos = photos.filter { it.category.isPlant }
                val online = !settings.offlineMode && settings.plantNetApiKey.isNotBlank()
                val fromPlantNet = if (online) {
                    tryOrNote(messages) {
                        plantNet.identify(plantPhotos.map { it.path to (it.category.plantNetOrgan ?: "auto") }, settings.plantNetApiKey)
                    }
                } else {
                    if (!settings.offlineMode) messages += "No Pl@ntNet key yet, so using the on-phone plant model"
                    emptyList()
                }
                if (fromPlantNet.isNotEmpty()) {
                    method = "Pl@ntNet, with all ${plantPhotos.size} plant photo${if (plantPhotos.size == 1) "" else "s"} sent together " +
                        "(" + plantPhotos.joinToString { it.category.label.lowercase() } + "). Pl@ntNet weighs each part itself and " +
                        "returns one combined % per species."
                    fromPlantNet
                } else {
                    onDeviceMethod("plant", plantPhotos.size)
                    onDeviceCombined(plantPhotos, OnDeviceClassifier.Model.PLANTS, settings.regionPlaceId, messages, perPhoto)
                }
            }

            else -> {
                messages += "No automatic identifier for this category. Try asking your PC."
                emptyList()
            }
        }
        val merged = resolveOnline(mergeNames(raw, settings.regionPlaceId), settings)
        val annotated = regions.annotate(merged, settings.regionPlaceId).take(5)
        if (raw.isNotEmpty() && annotated.isEmpty()) messages += "No confident matches"
        if (method != null && annotated.any { it.regionMatch == RegionMatch.NOT_RECORDED }) {
            method += " Species not recorded in ${settings.regionName} are listed after ones that are, whatever their %."
        }
        if (method != null && raw.any { it.scientificName.trim().split(Regex("\\s+")).size > 2 }) {
            method += " Subspecies are added into their species."
        }
        return Result(enrich(annotated, settings), messages, perPhoto, method)
    }

    /**
     * Guesses what a photo shows by running the on-phone bird, plant and insect models and taking the
     * one most sure of its top match. Null when none is reasonably sure.
     */
    suspend fun guessCategory(path: String): Category? {
        val tries = listOf(
            Category.BIRD to OnDeviceClassifier.Model.BIRDS,
            Category.LEAF to OnDeviceClassifier.Model.PLANTS,
            Category.INSECT to OnDeviceClassifier.Model.INSECTS,
        ).filter { onDevice.isAvailable(it.second) }
        val best = tries.map { (cat, model) ->
            cat to (catching { onDevice.classify(path, model, max = 1).firstOrNull()?.score }.getOrNull() ?: 0f)
        }.maxByOrNull { it.second } ?: return null
        return if (best.second >= 0.25f) best.first else null
    }

    /**
     * Identifies birds from a sound recording (48 kHz mono) with BirdNET, on the phone.
     * Species not recorded in the region are dropped unless [includeElsewhere].
     */
    suspend fun identifySong(samples: FloatArray, settings: AppSettings, includeElsewhere: Boolean): Result {
        val messages = mutableListOf<String>()
        if (!birdSong.isAvailable()) {
            return Result(emptyList(), listOf("The bird-song model isn't in this build."))
        }
        val heard = mergeNames(birdSong.toCandidates(birdSong.classify(samples, max = 25)), settings.regionPlaceId)
        val raw = resolveOnline(heard, settings)
        val annotated = regions.annotate(raw, settings.regionPlaceId)
            .filter { includeElsewhere || it.regionMatch != RegionMatch.NOT_RECORDED }
            .take(6)
        if (annotated.isEmpty()) {
            messages += if (raw.isEmpty()) "No birds heard clearly. Try again closer, or for longer."
            else "Only heard species that aren't recorded in ${settings.regionName}. Turn on \"Include other countries\" to see them."
        }
        val method = "BirdNET on the phone, listening in 3-second clips that overlap by half. Each bird's % is its " +
            "best clip; \"heard in N clips\" counts the clips where it scored at least 10%."
        return Result(enrich(annotated, settings), messages, method = method)
    }

    /**
     * Runs the on-phone model on each photo and combines them: a species' combined score is
     * 1 - Π(1 - pᵢ), so independent photos that agree push the score up.
     */
    private suspend fun onDeviceCombined(
        photos: List<Photo>,
        model: OnDeviceClassifier.Model,
        placeId: Int,
        messages: MutableList<String>,
        perPhotoOut: MutableList<PhotoResult>,
    ): List<Candidate> {
        val perPhoto = photos.map { p ->
            mergeNames(tryOrNote(messages) { onDevice.classify(p.path, model) }, placeId)
        }
        if (perPhoto.size > 1) {
            photos.forEachIndexed { i, p -> perPhotoOut += PhotoResult("Photo ${i + 1} (${p.category.label.lowercase()})", perPhoto[i].take(5)) }
        }
        if (perPhoto.size == 1) return perPhoto[0]
        return perPhoto.flatten()
            .groupBy { it.scientificName.lowercase() }
            .map { (_, group) ->
                val miss = group.fold(1.0) { acc, c -> acc * (1.0 - c.score.coerceIn(0f, 0.999f)) }
                group.maxBy { it.score }.copy(score = (1.0 - miss).toFloat())
            }
            .sortedByDescending { it.score }
    }

    /**
     * Models often list a subspecies and its species separately ("Porphyrio melanotus melanotus" and
     * "Porphyrio melanotus"), and use names that have since changed. Fold them into one entry per
     * species, under the name used now, with the combined score.
     */
    private suspend fun mergeNames(cands: List<Candidate>, placeId: Int): List<Candidate> =
        cands.map { c ->
            val species = SpeciesNames.speciesOf(c.scientificName)
            val now = regions.currentName(species, placeId)
            if (now == species) c.copy(scientificName = species) else renamed(c, species, now)
        }
            .groupBy { it.scientificName.lowercase() }
            .map { (_, group) ->
                group.maxBy { it.score }.copy(
                    score = group.sumOf { it.score.toDouble() }.toFloat().coerceAtMost(1f),
                    commonName = group.firstNotNullOfOrNull { it.commonName },
                )
            }
            .sortedByDescending { it.score }

    private fun renamed(c: Candidate, from: String, to: String) =
        c.copy(scientificName = to, note = listOfNotNull(c.note, "Older name: $from").joinToString(". "))

    /**
     * Catches renamed species the bundled list doesn't have. iNaturalist knows most older names, and
     * its id for the species is in the region pack beside the current name.
     */
    private suspend fun resolveOnline(cands: List<Candidate>, settings: AppSettings): List<Candidate> {
        val placeId = settings.regionPlaceId
        if (settings.offlineMode || !regions.hasPack(placeId)) return cands
        val resolved = coroutineScope {
            cands.mapIndexed { i, c ->
                async {
                    if (i >= 5 || !c.scientificName.contains(' ') || regions.find(placeId, c.scientificName) != null) return@async c
                    val id = catching { species.info(c.scientificName, placeId, offline = false) }.getOrNull()?.taxonId
                    val hit = id?.let { regions.findTaxon(placeId, it) }
                        ?.takeIf { SpeciesNames.sameEpithet(it.scientificName, c.scientificName) }
                        ?: return@async c
                    renamed(c, c.scientificName, hit.scientificName)
                }
            }.awaitAll()
        }
        return if (resolved == cands) cands else mergeNames(resolved, placeId)
    }

    /** Adds common and Māori names, a photo and native status to each match (cached, so cheap). */
    private suspend fun enrich(cands: List<Candidate>, settings: AppSettings): List<Candidate> = coroutineScope {
        cands.map { c ->
            async {
                val info = catching { species.info(c.scientificName, settings.regionPlaceId, settings.offlineMode) }.getOrNull()
                    ?: return@async c
                c.copy(
                    commonName = info.commonName ?: c.commonName,
                    photoUrl = info.photoUrl,
                    establishment = info.establishment ?: c.establishment,
                    maoriName = info.maoriName ?: SpeciesNames.maori(c.scientificName).firstOrNull(),
                    family = c.family ?: info.family,
                )
            }
        }.awaitAll()
    }

    suspend fun secondOpinion(photos: List<Photo>, settings: AppSettings): OllamaClient.Opinion {
        if (settings.offlineMode) throw IdentificationException("Offline mode is on")
        val label = photos.map { it.category.label }.distinct().joinToString(", ")
        val op = ollama.identify(photos.map { it.path }, label, settings.regionName, settings)
        val named = resolveOnline(mergeNames(op.candidates, settings.regionPlaceId), settings)
        return op.copy(candidates = enrich(regions.annotate(named, settings.regionPlaceId), settings))
    }

    private suspend fun tryOrNote(messages: MutableList<String>, block: suspend () -> List<Candidate>): List<Candidate> =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IdentificationException) {
            messages += e.message ?: "Identification failed"
            emptyList()
        } catch (e: Exception) {
            messages += "Identification failed: ${e.message ?: e.javaClass.simpleName}"
            emptyList()
        }
}
