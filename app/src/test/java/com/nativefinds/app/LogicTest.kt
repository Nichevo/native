package com.nativefinds.app

import com.nativefinds.app.backup.SqliteHeader
import com.nativefinds.app.data.AppSettings
import com.nativefinds.app.data.ExifDate
import com.nativefinds.app.ui.identify.mergeNotes
import com.nativefinds.app.util.LongTask
import com.nativefinds.app.util.catching
import com.nativefinds.app.util.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId

class LogicTest {
    private val nz = ZoneId.of("Pacific/Auckland")
    private val now = Instant.parse("2026-06-01T00:00:00Z").toEpochMilli()

    @Test fun jsonNullIsNotTheWordNull() {
        val o = JSONObject("""{"a":null,"b":"  ","c":" tui "}""")
        assertNull(o.text("a"))
        assertNull(o.text("b"))
        assertNull(o.text("missing"))
        assertEquals("tui", o.text("c"))
    }

    @Test fun exifDateUsesItsOffsetOrThePhonesZone() {
        val expected = Instant.parse("2026-01-31T01:05:09Z").toEpochMilli()
        assertEquals(expected, ExifDate.parse("2026:01:31 14:05:09", null, nz, now))
        assertEquals(expected, ExifDate.parse("2026:01:31 09:05:09", "+08:00", nz, now))
    }

    @Test fun unusableExifDatesAreIgnored() {
        assertNull(ExifDate.parse(null, null, nz, now))
        assertNull(ExifDate.parse("0000:00:00 00:00:00", null, nz, now))
        assertNull(ExifDate.parse("2030:01:01 00:00:00", null, nz, now))
    }

    @Test fun notesAddedInTheBackgroundSurviveAnEdit() {
        assertEquals("typed", mergeNotes("old", "typed", "old"))
        assertEquals("old\n\nPC AI: tui", mergeNotes("old", "old", "old\n\nPC AI: tui"))
        assertEquals("typed\n\nPC AI: tui", mergeNotes("old", "typed", "old\n\nPC AI: tui"))
        assertEquals("typed\n\nPC AI: tui", mergeNotes("", "typed", "PC AI: tui"))
    }

    @Test fun editingKeepsTheFindsOwnRegion() {
        val china = AppSettings(regionPlaceId = 6903, regionName = "China")
        assertEquals("New Zealand", china.forRegion(6803).regionName)
        assertEquals(china, china.forRegion(null))
        assertEquals(china, china.forRegion(6903))
    }

    @Test fun readsTheVersionOfABackup() {
        val f = File.createTempFile("backup", ".db")
        try {
            val bytes = ByteBuffer.allocate(100)
            bytes.put("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))
            bytes.putInt(60, 8)
            f.writeBytes(bytes.array())
            assertEquals(8, SqliteHeader.userVersion(f))
            f.writeText("<html>not a database, but long enough to have a header if it were one, honestly</html>")
            assertNull(SqliteHeader.userVersion(f))
            f.writeText("short")
            assertNull(SqliteHeader.userVersion(f))
        } finally {
            f.delete()
        }
    }

    @Test fun catchingLetsCancellationThrough() {
        assertTrue(catching { error("boom") }.isFailure)
        val thrown = runCatching { catching { throw CancellationException("replaced") } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    @Test fun longTaskRunsOnceAtATimeAndReportsFailure() = runBlocking {
        val task = LongTask(CoroutineScope(Dispatchers.Unconfined))
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        task.start("Working", "Failed") { runs++; progress(1, 4); gate.await(); "Done" }
        task.start("Working", "Failed") { runs++; "Again" }
        assertEquals(0.25f, task.state.value.progress)
        assertTrue(task.state.value.running)
        gate.complete(Unit)
        assertEquals(LongTask.State(message = "Done"), task.state.value)
        assertEquals(1, runs)
        task.start("Working", "Failed") { error("no signal") }
        assertEquals(LongTask.State(message = "Failed: no signal", failed = true), task.state.value)
    }
}
