package com.nativefinds.app.ui.identify

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.nativefinds.app.AppContainer
import com.nativefinds.app.audio.isAudioPath
import com.nativefinds.app.data.AppSettings
import com.nativefinds.app.data.Find
import com.nativefinds.app.data.FindPhoto
import com.nativefinds.app.data.PhotoStore
import com.nativefinds.app.data.SpeciesInfo
import com.nativefinds.app.id.Candidate
import com.nativefinds.app.id.Category
import com.nativefinds.app.id.IdHistory
import com.nativefinds.app.id.IdSource
import com.nativefinds.app.id.Identifier
import com.nativefinds.app.id.PcQueueWorker
import com.nativefinds.app.id.PcUnreachableException
import com.nativefinds.app.info.SpeciesHit
import com.nativefinds.app.info.SpeciesNames
import com.nativefinds.app.util.catching
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A photo in the find being built. [isNew] photos are deleted if you leave without saving. */
data class PhotoItem(val path: String, val category: Category, val isNew: Boolean)

data class IdentifyState(
    /** Set when editing an existing find instead of creating one. */
    val findId: Long? = null,
    val createdAt: Long? = null,
    /** Category for the next photo you add. */
    val category: Category = Category.LEAF,
    val photos: List<PhotoItem> = emptyList(),
    val removedPaths: List<String> = emptyList(),
    /** Sound recordings already on the find (kept as they are when editing). */
    val sounds: List<String> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracy: Float? = null,
    val locating: Boolean = false,
    val identifying: Boolean = false,
    val candidates: List<Candidate> = emptyList(),
    /** Scores from the previous run, keyed by lower-case scientific name, to show how they moved. */
    val previousScores: Map<String, Float> = emptyMap(),
    val messages: List<String> = emptyList(),
    val askingPc: Boolean = false,
    val pcUnreachable: Boolean = false,
    val pcNotes: String? = null,
    val selected: Candidate? = null,
    val selectedInfo: SpeciesInfo? = null,
    val loadingInfo: Boolean = false,
    val notes: String = "",
    val saving: Boolean = false,
    val settings: AppSettings = AppSettings(),
    /** Identifications made in this session, saved with the find so you can look back at them. */
    val runs: List<com.nativefinds.app.data.IdRun> = emptyList(),
    /** What the app guessed the first photo shows, and whether it's still working that out. */
    val guess: Category? = null,
    val guessing: Boolean = false,
    /** First photo taken but no type chosen or guessed yet. */
    val needsType: Boolean = false,
    /** The first photo came from the gallery, so [createdAt] is when it was taken (if known). */
    val fromGallery: Boolean = false,
) {
    val hasPhotos get() = photos.isNotEmpty()
    /** Photos or a kept sound recording: enough to save. */
    val hasMedia get() = photos.isNotEmpty() || sounds.isNotEmpty()
    val mainCategory get() = photos.firstOrNull()?.category ?: category
}

class IdentifyViewModel(private val c: AppContainer, private val editFindId: Long?) : ViewModel() {
    private val _state = MutableStateFlow(IdentifyState())
    val state: StateFlow<IdentifyState> = _state
    private var identifyJob: Job? = null
    private var locateJob: Job? = null
    /** False once the first photo turns out to be an older one, taken somewhere else. */
    private var autoLocate = true
    /** You tapped a match yourself, so new photos update its % but don't switch species. */
    private var picked = false
    private var original: Find? = null
    /** What prompted the next identification, for its history entry. */
    private var nextLabel: String? = null

    init {
        viewModelScope.launch { c.settings.settings.collect { s -> _state.update { it.copy(settings = s.forRegion(original?.regionPlaceId)) } } }
        if (editFindId != null) viewModelScope.launch { loadForEdit(editFindId) }
    }

    private suspend fun loadForEdit(id: Long) {
        val f = c.db.finds().get(id) ?: return
        original = f
        picked = c.db.idRuns().latest(id)?.kind == IdHistory.CHOICE
        _state.update { it.copy(settings = it.settings.forRegion(f.regionPlaceId)) }
        val cat = runCatching { Category.valueOf(f.category) }.getOrDefault(Category.OTHER)
        val stored = c.db.finds().photos(id)
        val sounds = stored.filter { isAudioPath(it.path) }.map { it.path }
            .ifEmpty { listOfNotNull(f.photoPath.takeIf(::isAudioPath)) }
        val photos = stored.filterNot { isAudioPath(it.path) }.map {
            PhotoItem(it.path, runCatching { Category.valueOf(it.category) }.getOrDefault(cat), isNew = false)
        }.ifEmpty { listOfNotNull(PhotoItem(f.photoPath, cat, isNew = false).takeUnless { isAudioPath(f.photoPath) }) }
        val sel = f.scientificName?.let {
            Candidate(it, f.commonName, f.confidence ?: 1f, IdSource.entries.firstOrNull { s -> s.label == f.idSource } ?: IdSource.MANUAL)
        }
        _state.update {
            it.copy(
                findId = id, createdAt = f.createdAt, category = cat, photos = photos, sounds = sounds,
                latitude = f.latitude, longitude = f.longitude, accuracy = f.accuracyMeters,
                notes = f.notes, selected = sel,
            )
        }
        sel?.let { select(it) }
    }

    fun setCategory(cat: Category) {
        val st = _state.value
        // The first photos have no settled type yet: this is the answer, whatever the guess would have been.
        val choosing = st.hasPhotos && (st.needsType || st.guessing)
        // With a single photo, changing the category re-labels that photo and re-runs identification.
        val relabelling = st.photos.size == 1 && st.photos[0].category != cat
        _state.update { it.copy(category = cat, needsType = false, guessing = false) }
        if (!choosing && !relabelling) return
        val old = st.photos[0].category
        if (!choosing && old != cat && !(old.isPlant && cat.isPlant) && st.selected?.source != IdSource.MANUAL) {
            // A species matched as a plant can't stay chosen for what turns out to be a gecko.
            picked = false
            _state.update { it.copy(selected = null, selectedInfo = null, candidates = emptyList(), pcNotes = null) }
        }
        _state.update { it.copy(photos = it.photos.map { p -> p.copy(category = cat) }) }
        nextLabel = if (choosing) "First photo: ${cat.label.lowercase()}" else "Changed the photo to ${cat.label.lowercase()}"
        identify()
    }

    /** Chooses what the next photo will show, without relabelling photos already taken. */
    fun setNextCategory(cat: Category) = _state.update { it.copy(category = cat) }

    /** Where the camera should write: the file's path (keep it for [onCaptured]) and the address to give the camera. */
    fun newCapture(): Pair<String, Uri> {
        val (file, uri) = c.photos.newCaptureTarget()
        return file.path to uri
    }

    /** [path] comes from the screen, which remembers it even if Android closed the app while the camera was open. */
    fun onCaptured(success: Boolean, path: String?) {
        val f = File(path ?: return)
        if (!success || !f.exists() || f.length() == 0L) return
        viewModelScope.launch {
            if (c.settings.current().saveToGallery) {
                val ok = withContext(Dispatchers.IO) { c.photos.saveToGallery(f) }
                if (!ok) _state.update { it.copy(messages = it.messages + "Couldn't also save the photo to your gallery") }
            }
            addPhoto(Uri.fromFile(f), origin = null)
        }
    }

    fun onPicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch { addPhoto(uri, origin = withContext(Dispatchers.IO) { c.photos.readOrigin(uri) }) }
    }

    /** [origin] is when and where a gallery photo was taken; null for one just taken with the camera. */
    private suspend fun addPhoto(uri: Uri, origin: PhotoStore.Origin?) {
        val file = catching { withContext(Dispatchers.IO) { c.photos.importPhoto(uri) } }.getOrElse { e ->
            _state.update { it.copy(messages = listOf("Couldn't read the photo: ${e.message}")) }
            return
        }
        c.photos.clearCaptures()
        val first = !_state.value.hasPhotos
        _state.update { it.copy(photos = it.photos + PhotoItem(file.absolutePath, it.category, isNew = true)) }
        val n = _state.value.photos.size
        val isNewFind = _state.value.findId == null
        // The find's date and place are those of the first photo; editing keeps the original ones.
        if (first && isNewFind) setOrigin(origin)
        // A new find's first photo: work out what it shows, then identify.
        if (n == 1 && isNewFind) {
            _state.update { it.copy(guessing = true) }
            val g = catching { c.identifier.guessCategory(file.absolutePath) }.getOrNull()
            // You may have picked the type yourself, or removed the photo, while it was working.
            if (!_state.value.guessing) return
            if (g == null) {
                _state.update { it.copy(guessing = false, guess = null, needsType = true) }
                return
            }
            _state.update {
                it.copy(guessing = false, guess = g, category = g, photos = it.photos.map { p -> p.copy(category = g) })
            }
        } else if (_state.value.guessing || _state.value.needsType) {
            return // identified together with the first photo, once its type is known
        }
        nextLabel = if (n == 1) "First photo: ${_state.value.category.label.lowercase()}" else "Added photo $n: ${_state.value.category.label.lowercase()}"
        identify()
    }

    /** Dates and places a new find. An older gallery photo mustn't be saved as found here and now. */
    private fun setOrigin(origin: PhotoStore.Origin?) {
        val justTaken = origin == null || (origin.takenAt != null && System.currentTimeMillis() - origin.takenAt < JUST_TAKEN_MS)
        autoLocate = justTaken && origin?.location == null
        if (autoLocate) {
            _state.update { it.copy(createdAt = origin?.takenAt, fromGallery = origin != null) }
            locate()
        } else {
            locateJob?.cancel()
            _state.update {
                it.copy(
                    createdAt = origin?.takenAt, fromGallery = true, locating = false,
                    latitude = origin?.location?.first, longitude = origin?.location?.second, accuracy = null,
                )
            }
        }
    }

    fun removePhoto(path: String) {
        val st = _state.value
        val item = st.photos.firstOrNull { it.path == path } ?: return
        if (item.isNew) c.photos.delete(path)
        // The guess was about the photo that's going; ask instead if there are others.
        val stillUntyped = st.photos.size > 1 && (st.guessing || st.needsType)
        _state.update {
            it.copy(
                guessing = false,
                needsType = stillUntyped,
                photos = it.photos.filterNot { p -> p.path == path },
                removedPaths = if (item.isNew) it.removedPaths else it.removedPaths + path,
            )
        }
        if (stillUntyped) return
        if (_state.value.hasPhotos) {
            nextLabel = "Removed a photo (${_state.value.photos.size} left)"
            identify()
            return
        }
        identifyJob?.cancel()
        _state.update { it.copy(identifying = false, candidates = emptyList(), guess = null, pcNotes = null) }
        if (st.findId == null && st.selected?.source != IdSource.MANUAL) { picked = false; select(null) }
    }

    /** Location permission was just granted. */
    fun onLocationAllowed() {
        if (autoLocate && _state.value.latitude == null) locate()
    }

    fun locate() {
        locateJob?.cancel()
        locateJob = viewModelScope.launch {
            _state.update { it.copy(locating = true) }
            val loc = c.location.current()
            _state.update {
                it.copy(
                    locating = false,
                    latitude = loc?.latitude ?: it.latitude,
                    longitude = loc?.longitude ?: it.longitude,
                    accuracy = loc?.accuracy ?: it.accuracy,
                )
            }
        }
    }

    /** You placed the find on the map, which beats any GPS fix still on its way. */
    fun setLocation(latitude: Double, longitude: Double) {
        locateJob?.cancel()
        autoLocate = false
        _state.update { it.copy(locating = false, latitude = latitude, longitude = longitude, accuracy = null) }
    }

    private fun currentPhotos() = _state.value.photos.map { Identifier.Photo(it.path, it.category) }

    fun identify() {
        if (!_state.value.hasPhotos) return
        val prompt = nextLabel
        nextLabel = null
        // Only the latest run counts: a slow earlier one must not overwrite it.
        identifyJob?.cancel()
        identifyJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    identifying = true,
                    previousScores = it.candidates.associate { c -> c.scientificName.lowercase() to c.score },
                    messages = emptyList(),
                )
            }
            val s = c.settings.current().forRegion(original?.regionPlaceId)
            val r = catching { c.identifier.identify(currentPhotos(), s) }.getOrElse { e ->
                _state.update { it.copy(identifying = false, messages = listOf("Identification failed: ${e.message}")) }
                return@launch
            }
            val label = prompt ?: "Identified again with ${_state.value.photos.size} photo${if (_state.value.photos.size == 1) "" else "s"}"
            val run = IdHistory.run(
                0, System.currentTimeMillis(), IdHistory.AUTO, label, r.method, r.candidates, r.perPhoto,
            )
            _state.update {
                it.copy(
                    identifying = false, candidates = r.candidates, messages = r.messages,
                    runs = if (r.candidates.isEmpty() && r.method == null) it.runs else it.runs + run,
                )
            }
            val sel = _state.value.selected
            when {
                sel == null || !keepsSelection(sel) -> {
                    val top = r.candidates.firstOrNull()
                    // No matches now: don't leave a new find on what an earlier photo matched.
                    if (top != null) select(top)
                    else if (sel != null && sel.source != IdSource.PC_AI && editFindId == null) select(null)
                }
                sel.source != IdSource.MANUAL -> r.candidates.firstOrNull { it.scientificName.equals(sel.scientificName, ignoreCase = true) }
                    ?.let { select(it) }
            }
        }
    }

    fun askPc() {
        if (!_state.value.hasPhotos) return
        viewModelScope.launch {
            _state.update { it.copy(askingPc = true, pcUnreachable = false) }
            val s = c.settings.current().forRegion(original?.regionPlaceId)
            val result = catching { c.identifier.secondOpinion(currentPhotos(), s) }
            _state.update { st ->
                result.fold(
                    onSuccess = { op ->
                        val others = st.candidates.filterNot { it.source == IdSource.PC_AI }
                        val n = st.photos.size
                        val pcRun = IdHistory.run(
                            0, System.currentTimeMillis(), IdHistory.PC, "Asked my PC",
                            "Your PC's AI model (${s.pcAiModel}) looked at all $n photo${if (n == 1) "" else "s"} together. " +
                                "Its % is the model's own estimate of how sure it is, not a calculated probability." +
                                (op.notes?.let { " It said: $it" } ?: ""),
                            op.candidates,
                        )
                        st.copy(
                            askingPc = false,
                            runs = st.runs + pcRun,
                            candidates = op.candidates + others,
                            pcNotes = op.notes,
                            messages = if (op.candidates.isEmpty()) st.messages + "Your PC couldn't name a species" else st.messages,
                        )
                    },
                    onFailure = { e ->
                        st.copy(
                            askingPc = false,
                            pcUnreachable = e is PcUnreachableException,
                            messages = st.messages + (e.message ?: "PC AI failed"),
                        )
                    },
                )
            }
            val sel = _state.value.selected
            if (sel == null || !keepsSelection(sel)) result.getOrNull()?.candidates?.firstOrNull()?.let { select(it) }
        }
    }

    /** Whether [sel] was your own choice, which automatic results mustn't replace. */
    private fun keepsSelection(sel: Candidate) = picked || sel.source == IdSource.MANUAL

    /** You tapped a match. */
    fun pick(candidate: Candidate) {
        picked = true
        select(candidate)
    }

    private fun select(candidate: Candidate?) {
        _state.update { it.copy(selected = candidate, selectedInfo = null) }
        if (candidate == null) return
        viewModelScope.launch {
            _state.update { it.copy(loadingInfo = true) }
            val s = c.settings.current().forRegion(original?.regionPlaceId)
            val info = c.species.info(candidate.scientificName, s.regionPlaceId, s.offlineMode)
            _state.update { if (it.selected == candidate) it.copy(selectedInfo = info, loadingInfo = false) else it }
        }
    }

    fun enterManually(name: String) {
        if (name.isBlank()) return
        select(Candidate(SpeciesNames.current(name.trim()), commonName = null, score = 1f, source = IdSource.MANUAL))
    }

    /** You chose a species by name. */
    fun enter(hit: SpeciesHit) = select(
        Candidate(
            hit.scientificName, hit.commonName, score = 1f, source = IdSource.MANUAL,
            establishment = hit.establishment, photoUrl = hit.photoUrl, maoriName = hit.maoriName,
        ),
    )

    fun setNotes(n: String) = _state.update { it.copy(notes = n) }

    /** Saves the find. With [askPcLater], it's queued for your PC to look at when it's reachable. */
    fun save(askPcLater: Boolean = false, onSaved: (Long) -> Unit) {
        val st = _state.value
        if (!st.hasMedia || st.saving) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val saved = catching { store(st, askPcLater) }.getOrElse { e ->
                _state.update { it.copy(saving = false, messages = it.messages + "Couldn't save the find: ${e.message}") }
                return@launch
            }
            st.removedPaths.forEach { c.photos.delete(it) }
            if (saved.pendingPc) PcQueueWorker.runNow(c.appContext)
            if (st.findId == null && st.locating && st.latitude == null) c.fillLocationLater(listOf(saved.id))
            _state.value = IdentifyState(settings = st.settings) // photos now belong to the find
            onSaved(saved.id)
        }
    }

    /** Writes the find, its photos and its ID history together, so a failure can't leave half of them. */
    private suspend fun store(st: IdentifyState, askPcLater: Boolean): Find = c.db.withTransaction {
        val sel = st.selected
        val info = st.selectedInfo
        val base = original
        // The PC may have answered in the background since this find was opened.
        val current = st.findId?.let { c.db.finds().get(it) }
        val typed = if (base == null || current == null) st.notes else mergeNotes(base.notes, st.notes, current.notes)
        val notes = listOfNotNull(typed.takeIf { it.isNotBlank() }, st.pcNotes?.let { "PC AI: $it" }).joinToString("\n\n")
        val sameSpecies = base?.takeIf { sel != null && sel.scientificName.equals(it.scientificName, ignoreCase = true) }
        val edited = Find(
            id = st.findId ?: 0,
            photoPath = st.photos.firstOrNull()?.path ?: st.sounds.first(),
            createdAt = st.createdAt ?: System.currentTimeMillis(),
            latitude = st.latitude,
            longitude = st.longitude,
            accuracyMeters = st.accuracy,
            category = st.mainCategory.name,
            scientificName = sel?.scientificName,
            commonName = info?.commonName ?: sel?.commonName,
            confidence = sel?.score,
            idSource = sel?.source?.label,
            taxonId = info?.taxonId ?: sameSpecies?.taxonId,
            establishment = info?.establishment ?: sel?.establishment ?: sameSpecies?.establishment,
            regionPlaceId = base?.regionPlaceId ?: st.settings.regionPlaceId,
            notes = notes,
            pendingPc = askPcLater || (current?.pendingPc ?: false),
        )
        val answeredMeanwhile = current?.takeIf { sel == null && base?.scientificName == null && it.scientificName != null }
        val find = if (answeredMeanwhile == null) edited else edited.copy(
            scientificName = answeredMeanwhile.scientificName, commonName = answeredMeanwhile.commonName,
            confidence = answeredMeanwhile.confidence, idSource = answeredMeanwhile.idSource,
            taxonId = answeredMeanwhile.taxonId, establishment = answeredMeanwhile.establishment,
        )
        val id = if (st.findId == null) {
            c.db.finds().insert(find)
        } else {
            c.db.finds().update(find)
            c.db.finds().deletePhotos(st.findId)
            st.findId
        }
        val now = System.currentTimeMillis()
        c.db.finds().insertPhotos(
            st.photos.mapIndexed { i, p -> FindPhoto(findId = id, path = p.path, category = p.category.name, addedAt = now + i) } +
                st.sounds.mapIndexed { i, p -> FindPhoto(findId = id, path = p, category = "SOUND", addedAt = now + st.photos.size + i) },
        )
        // Keep this session's identifications, and note the species you chose if it wasn't simply the top match.
        val lastTop = st.runs.lastOrNull { it.kind != IdHistory.CHOICE }
            ?.let { IdHistory.candidates(it).firstOrNull()?.scientificName }
        val changed = sel != null && if (base == null) !sel.scientificName.equals(lastTop, ignoreCase = true)
            else !sel.scientificName.equals(base.scientificName, ignoreCase = true)
        val choice = if (changed && sel != null) listOf(
            IdHistory.run(
                id, now, IdHistory.CHOICE,
                (if (base?.scientificName != null) "You changed it to " else "You chose ") + (info?.commonName ?: sel.commonName ?: sel.scientificName),
                if (sel.source == IdSource.MANUAL) "Entered by hand." else "Picked from the matches (${(sel.score * 100).toInt()}% from ${sel.source.label}).",
                emptyList(), chosen = sel.scientificName,
            ),
        ) else emptyList()
        c.db.idRuns().insert(st.runs.map { it.copy(findId = id) } + choice)
        find.copy(id = id)
    }

    /** Leaving without saving: remove photos added in this session only. */
    fun discard() {
        identifyJob?.cancel()
        _state.value.photos.filter { it.isNew }.forEach { c.photos.delete(it.path) }
        c.photos.clearCaptures()
        _state.update { IdentifyState(settings = it.settings) }
    }

    private companion object {
        /** A gallery photo this recent was almost certainly taken where you still are. */
        const val JUST_TAKEN_MS = 30 * 60 * 1000L
    }
}

/**
 * Notes for a find edited while something else (the PC AI) may have added to them: [opened] is what
 * editing started from, [typed] what you left, [saved] what's stored now.
 */
internal fun mergeNotes(opened: String, typed: String, saved: String): String = when {
    saved == opened -> typed
    typed == opened -> saved
    saved.startsWith(opened) -> (typed.trimEnd() + "\n\n" + saved.removePrefix(opened).trimStart()).trim()
    else -> typed
}
