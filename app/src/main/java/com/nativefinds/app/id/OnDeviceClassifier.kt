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
 * Runs Google's AIY bird and plant classifiers on the phone. Labels in these models are scientific
 * names; "background" / "None" labels are dropped.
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
                    .filterNot { isBackground(it.label) || isBackground(it.displayName) }
                    .sortedByDescending { it.score }
                    .take(max)
                    .map {
                        val label = it.label.ifBlank { it.displayName }
                        // displayName in these models is a Knowledge Graph id like "/m/03nrd74", not a name.
                        val display = it.displayName?.trim().orEmpty()
                        Candidate(
                            scientificName = label.trim(),
                            commonName = display.takeIf { d -> d.isNotBlank() && d != label && !d.startsWith("/") },
                            score = it.score,
                            source = IdSource.ON_DEVICE,
                        )
                    }
            }
        }

    private companion object {
        const val MAX_RESULTS = 15
    }

    private fun isBackground(label: String?): Boolean {
        val l = label?.trim()?.lowercase() ?: return false
        return l == "background" || l == "none" || l.isEmpty()
    }
}
