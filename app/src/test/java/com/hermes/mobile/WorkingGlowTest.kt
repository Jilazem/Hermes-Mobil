package com.hermes.mobile

import com.hermes.mobile.ui.workingGlow
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkingGlowTest {
    @Test fun brightestAtTheHighlightAndDarkOppositeIt() {
        assertEquals(1f, workingGlow(0.3f, 0.3f), 1e-4f)
        assertEquals(0f, workingGlow(0.8f, 0.3f), 1e-4f)
    }

    @Test fun theHighlightWrapsRoundTheCardSeam() {
        // 0.98 and 0.02 are neighbours on the loop, so the arc continues across the seam.
        assertEquals(workingGlow(0.02f, 0.0f), workingGlow(0.98f, 0.0f), 1e-4f)
        assertEquals(true, workingGlow(0.98f, 0.02f) > 0.5f)
    }
}
