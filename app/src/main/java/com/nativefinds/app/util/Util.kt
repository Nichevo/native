package com.nativefinds.app.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * runCatching for suspend code. Plain runCatching also swallows coroutine cancellation, so work that
 * was replaced by newer work carries on and reports "was cancelled" as if it were a real error.
 */
inline fun <T> catching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

/** The text at [name], or null when it's missing, blank or JSON null (which optString returns as "null"). */
fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).trim().ifEmpty { null }

/** Opens another app (maps, browser, dialler), or says so when the phone has none that can. */
fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can open that", Toast.LENGTH_SHORT).show()
    }
}
