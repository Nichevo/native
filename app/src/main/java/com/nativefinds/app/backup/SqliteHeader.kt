package com.nativefinds.app.backup

import java.io.DataInputStream
import java.io.EOFException
import java.io.File

/** Reads just enough of a database file to check it before restoring it. */
object SqliteHeader {
    private const val MAGIC = "SQLite format 3\u0000"
    private const val USER_VERSION_OFFSET = 60

    /** The database version the app stored in [file], or null if it isn't a SQLite database. */
    fun userVersion(file: File): Int? = try {
        DataInputStream(file.inputStream().buffered()).use { input ->
            val header = ByteArray(USER_VERSION_OFFSET)
            input.readFully(header)
            if (String(header, 0, MAGIC.length, Charsets.US_ASCII) == MAGIC) input.readInt() else null
        }
    } catch (_: EOFException) {
        null
    }
}
