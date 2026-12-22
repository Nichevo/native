package com.nativefinds.app

import com.nativefinds.app.info.SpeciesNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSpeciesNameTest {
    @Test fun nameIsFoundWhicheverFieldHoldsIt() {
        assertEquals("Turdus merula", SpeciesNames.fromModel("/m/0197mw", "Turdus merula"))
        assertEquals("Turdus merula", SpeciesNames.fromModel("Turdus merula", "/m/0197mw"))
        assertEquals("Porzana carolina", SpeciesNames.fromModel("/g/11c5fzd0l_", "Porzana carolina"))
        assertEquals("Anas superciliosa", SpeciesNames.fromModel("123676", " Anas superciliosa "))
        assertEquals("Turdus merula", SpeciesNames.fromModel("Turdus merula", null))
    }

    @Test fun backgroundAndBareIdsAreDropped() {
        assertNull(SpeciesNames.fromModel("background", "None"))
        assertNull(SpeciesNames.fromModel("/m/0197mw", ""))
        assertNull(SpeciesNames.fromModel(null, null))
    }

    @Test fun modelIdsAreRecognised() {
        assertTrue(SpeciesNames.isModelId("/m/0197mw"))
        assertTrue(SpeciesNames.isModelId("9144"))
        assertFalse(SpeciesNames.isModelId("Turdus merula"))
        assertFalse(SpeciesNames.isModelId(""))
    }
}
