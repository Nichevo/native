package com.nativefinds.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Where photos live: a temporary capture file, then a permanent, upright, size-limited copy. */
class PhotoStore(private val context: Context) {
    private val photosDir = File(context.filesDir, "photos").apply { mkdirs() }
    private val captureDir = File(context.cacheDir, "capture").apply { mkdirs() }

    /** A fresh file + content URI for the camera app to write into. */
    fun newCaptureTarget(): Pair<File, Uri> {
        val f = File(captureDir, "capture-${System.currentTimeMillis()}.jpg")
        return f to FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    }

    /** When and where a gallery photo was taken. Android's photo picker usually strips the location. */
    data class Origin(val takenAt: Long?, val location: Pair<Double, Double>?)

    fun readOrigin(uri: Uri): Origin = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            Origin(
                takenAt = ExifDate.parse(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
                ),
                location = exif.latLong?.let { it[0] to it[1] },
            )
        }
    }.getOrNull() ?: Origin(null, null)

    /**
     * Copies an image into permanent storage, rotated upright and scaled to at most [maxSide] px.
     * Returns the new file.
     */
    fun importPhoto(uri: Uri, maxSide: Int = 2048): File {
        val resolver = context.contentResolver
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Could not read the photo")

        val upright = rotate(decoded, orientation)
        val scaled = scaleDown(upright, maxSide)
        val out = File(photosDir, "${UUID.randomUUID()}.jpg")
        out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return out
    }

    /**
     * Copies a camera capture, untouched (full size, with its EXIF), into the phone's gallery under
     * Pictures/Native Finds. Returns false if the gallery refused it.
     */
    fun saveToGallery(file: File): Boolean = runCatching {
        val name = "NativeFinds_${System.currentTimeMillis()}.jpg"
        val resolver = context.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Native Finds")
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
            values.clear()
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Native Finds")
            dir.mkdirs()
            val dest = File(dir, name)
            file.copyTo(dest)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.path), arrayOf("image/jpeg"), null)
        }
        true
    }.getOrDefault(false)

    /** A new file in permanent storage for a sound recording. */
    fun newSoundFile(): File = File(photosDir, "sound-${UUID.randomUUID()}.wav")

    fun delete(path: String) {
        runCatching { File(path).delete() }
    }

    fun clearCaptures() {
        captureDir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        fun loadBitmap(path: String, maxSide: Int): Bitmap {
            val bmp = BitmapFactory.decodeFile(path) ?: error("Could not read $path")
            val scaled = scaleDown(bmp, maxSide)
            // The on-phone models only take ARGB_8888; a deep-colour image decodes to another format.
            return if (scaled.config == Bitmap.Config.ARGB_8888) scaled
            else scaled.copy(Bitmap.Config.ARGB_8888, false) ?: error("Could not read $path")
        }

        fun jpegBytes(path: String, maxSide: Int, quality: Int = 85): ByteArray {
            val bmp = loadBitmap(path, maxSide)
            return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); it.toByteArray() }
        }

        fun scaleDown(bmp: Bitmap, maxSide: Int): Bitmap {
            val longest = maxOf(bmp.width, bmp.height)
            if (longest <= maxSide) return bmp
            val f = maxSide.toFloat() / longest
            return Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt(), (bmp.height * f).toInt(), true)
        }

        private fun rotate(bmp: Bitmap, orientation: Int): Bitmap {
            val m = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                else -> return bmp
            }
            return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
    }
}
