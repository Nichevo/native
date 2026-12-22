package com.nativefinds.app.id

import android.content.Context
import com.nativefinds.app.data.PhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.task.vision.classifier.ImageClassifier

/**
 * Runs Google's AIY bird and plant classifiers on the phone. These models know species by
 * scientific name only; "background" / "None" results are dropped.
 */
class OnDeviceClassifier(private val context: Context) {
    enum class Model(val asset: String) {
        BIRDS("models/birds.tflite"),
        PLANTS("models/plants.tflite"),
        INSECTS("models/insects.tflite"),
    }

    /** Classifiers are loaded once and shared, so this can't depend on how many results one caller wants. */
    private val loaded = mutableMapOf<Model, ImageClassifier>()
    private val lock = Mutex()

    fun isAvailable(model: Model): Boolean =
        runCatching { context.assets.open(model.asset).use { true } }.getOrDefault(false)

    suspend fun classify(photoPath: String, model: Model, max: Int = 10): List<Candidate> =
        withContext(Dispatchers.Default) {
            if (!isAvailable(model)) {
                throw IdentificationException(
                    "The on-phone ${model.name.lowercase()} model isn't included in this build",
                )
            }
            lock.withLock {
                val classifier = loaded.getOrPut(model) {
                    val options = ImageClassifier.ImageClassifierOptions.builder()
                        .setMaxResults(MAX_RESULTS)
                        .build()
                    ImageClassifier.createFromFileAndOptions(context, model.asset, options)
                }
                val bitmap = PhotoStore.loadBitmap(photoPath, maxSide = 1024)
                val results = classifier.classify(TensorImage.fromBitmap(bitmap))
                results.flatMap { it.categories }
                    .mapNotNull {
                        val name = modelSpeciesName(it.label, it.displayName) ?: return@mapNotNull null
                        Candidate(scientificName = name, commonName = null, score = it.score, source = IdSource.ON_DEVICE)
                    }
                    .sortedByDescending { it.score }
                    .take(max)
            }
        }

    private companion object {
        const val MAX_RESULTS = 15
    }
}

/**
 * The scientific name in a model's result, or null for "background" / "None". Each result carries the
 * name and an id ("/m/03nrd74", "/g/11c5fzd0l_" or a bare number), and either can be the label.
 */
internal fun modelSpeciesName(label: String?, displayName: String?): String? {
    val parts = listOfNotNull(label, displayName).map { it.trim() }
    if (parts.any { it.equals("background", ignoreCase = true) || it.equals("none", ignoreCase = true) }) return null
    return parts.firstOrNull { p -> p.isNotEmpty() && !p.startsWith("/") && !p.all { it.isDigit() } }
}
