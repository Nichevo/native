package com.nativefinds.app

import com.nativefinds.app.id.modelSpeciesName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSpeciesNameTest {
    @Test fun nameIsFoundWhicheverFieldHoldsIt() {
        assertEquals("Turdus merula", modelSpeciesName("/m/0197mw", "Turdus merula"))
        assertEquals("Turdus merula", modelSpeciesName("Turdus merula", "/m/0197mw"))
        assertEquals("Porzana carolina", modelSpeciesName("/g/11c5fzd0l_", "Porzana carolina"))
        assertEquals("Anas superciliosa", modelSpeciesName("123676", " Anas superciliosa "))
        assertEquals("Turdus merula", modelSpeciesName("Turdus merula", null))
    }

    @Test fun backgroundAndBareIdsAreDropped() {
        assertNull(modelSpeciesName("background", "None"))
        assertNull(modelSpeciesName("/m/0197mw", ""))
        assertNull(modelSpeciesName(null, null))
    }
}
