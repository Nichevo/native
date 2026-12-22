package com.nativefinds.app

import com.nativefinds.app.info.SpeciesHit
import com.nativefinds.app.info.SpeciesNames
import com.nativefinds.app.info.SpeciesSearch
import com.nativefinds.app.ui.map.wrapLongitude
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Runs against the bundled lists themselves, so a bad row fails the build. */
class SpeciesNamesTest {
    private fun asset(name: String) = File("src/main/assets/names/$name").readLines()

    @Before fun load() = SpeciesNames.load(asset("synonyms.csv"), asset("maori.csv"))

    @Test fun olderNamesBecomeCurrentOnes() {
        assertEquals("Anarhynchus bicinctus", SpeciesNames.current("Charadrius bicinctus"))
        assertEquals("Jacobaea vulgaris", SpeciesNames.current("senecio jacobaea"))
        assertEquals("Prosthemadera novaeseelandiae", SpeciesNames.current("Prosthemadera novaeseelandiae"))
        assertEquals(listOf("Charadrius bicinctus"), SpeciesNames.former("Anarhynchus bicinctus"))
    }

    @Test fun splitSpeciesAreNotGuessed() {
        assertEquals("Bubulcus ibis", SpeciesNames.current("Bubulcus ibis"))
        assertEquals(listOf("Ardea ibis", "Ardea coromanda"), SpeciesNames.options("Bubulcus ibis"))
    }

    @Test fun listsAreWellFormed() {
        for (file in listOf("synonyms.csv", "maori.csv")) {
            val rows = asset(file).filter { it.isNotBlank() && !it.startsWith("#") }
            rows.forEach { row ->
                val (name, others) = row.split(",").also { assertEquals(row, 2, it.size) }
                assertTrue(row, name.first().isUpperCase() && name.contains(' ') && others.split("/").all { it.isNotBlank() })
            }
            val names = rows.map { it.substringBefore(",").lowercase() }
            assertEquals("$file repeats a name", names.toSet().size, names.size)
        }
        // A new name that is itself listed as old would need two steps.
        asset("synonyms.csv").filterNot { it.startsWith("#") }.flatMap { it.substringAfter(",").split("/") }
            .forEach { assertTrue(it, SpeciesNames.options(it).isEmpty()) }
    }

    @Test fun keyJoinsSubspeciesAndOldNamesButNotHybrids() {
        assertEquals(SpeciesNames.key("Porphyrio melanotus"), SpeciesNames.key("Porphyrio melanotus melanotus"))
        assertEquals(SpeciesNames.key("Anarhynchus bicinctus"), SpeciesNames.key("Charadrius bicinctus"))
        assertEquals(SpeciesNames.key("Crocosmia x crocosmiiflora"), SpeciesNames.key("Crocosmia × crocosmiiflora"))
        assertEquals(SpeciesNames.key("Salix × fragilis"), SpeciesNames.key("Salix fragilis"))
        assertFalse(SpeciesNames.key("Crocosmia × crocosmiiflora") == SpeciesNames.key("Crocosmia × other"))
        assertEquals("cotoneaster *", SpeciesNames.key("Cotoneaster *"))
    }

    @Test fun sameEpithetAllowsForTheGenusEnding() {
        assertTrue(SpeciesNames.sameEpithet("Blechnum fluviatile", "Cranfillia fluviatilis"))
        assertTrue(SpeciesNames.sameEpithet("Crocosmia x crocosmiiflora", "Crocosmia × crocosmiiflora"))
        assertFalse(SpeciesNames.sameEpithet("Senecio jacobaea", "Jacobaea vulgaris"))
        assertFalse(SpeciesNames.sameEpithet("Coprosma", "Coprosma"))
    }

    @Test fun searchIgnoresMacronsAndKnowsMaoriNames() {
        assertEquals("tui", SpeciesNames.fold(" Tūī "))
        assertTrue(SpeciesNames.matches(SpeciesNames.fold("kereru"), "Hemiphaga novaeseelandiae", "New Zealand Pigeon"))
        assertTrue(SpeciesNames.matches(SpeciesNames.fold("Kererū"), "Hemiphaga novaeseelandiae", null))
        assertTrue(SpeciesNames.matches("pigeon", "Hemiphaga novaeseelandiae", "New Zealand Pigeon"))
        assertFalse(SpeciesNames.matches("tui", "Hemiphaga novaeseelandiae", "New Zealand Pigeon"))
        assertTrue(SpeciesNames.matches("", null, null))
    }

    @Test fun searchPutsTheClosestNamesFirst() {
        assertEquals(0, SpeciesSearch.rank("tui", "tui"))
        assertEquals(1, SpeciesSearch.rank("tuituia", "tui"))
        assertEquals(2, SpeciesSearch.rank("new zealand pigeon", "pig"))
        assertEquals(3, SpeciesSearch.rank("spigeon", "pig"))
        assertNull(SpeciesSearch.rank("kea", "tui"))
        val phone = SpeciesHit("Nestor notabilis", "Kea", "kea", null, "endemic")
        val online = listOf(phone.copy(scientificName = "nestor notabilis", establishment = null), phone.copy(scientificName = "Nestor meridionalis"))
        assertEquals(listOf(phone, online[1]), SpeciesSearch.combine(listOf(phone), online))
    }

    @Test fun longitudeStaysInRangeAcrossTheDateLine() {
        assertEquals(-179.0, wrapLongitude(181.0), 1e-9)
        assertEquals(179.0, wrapLongitude(-181.0), 1e-9)
        assertEquals(174.7, wrapLongitude(174.7), 1e-9)
        assertEquals(174.7, wrapLongitude(174.7 - 360), 1e-9)
    }
}
