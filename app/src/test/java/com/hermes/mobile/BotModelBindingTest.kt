package com.hermes.mobile

import com.hermes.mobile.ui.initialModelBinding
import org.junit.Assert.assertEquals
import org.junit.Test

class BotModelBindingTest {
    @Test fun newBotWithoutModelStartsOnNousFreePool() {
        assertEquals("nous_free", initialModelBinding("", "", isNew = true))
    }

    @Test fun savedChoicesAreNeverRewritten() {
        assertEquals("inherit", initialModelBinding("inherit", "", isNew = false))
        assertEquals("nous_free", initialModelBinding("nous_free", "", isNew = false))
        assertEquals("override", initialModelBinding("override", "anthropic/claude-paid", isNew = false))
    }

    @Test fun legacyNamedModelStaysACustomOverride() {
        assertEquals("override", initialModelBinding("", "openai/gpt-paid", isNew = false))
        assertEquals("override", initialModelBinding("inherit", "openai/gpt-paid", isNew = false))
        assertEquals("inherit", initialModelBinding("", "", isNew = false))
    }
}
