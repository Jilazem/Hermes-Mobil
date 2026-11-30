package com.hermes.mobile

import com.hermes.mobile.data.HermesWebAppearance
import org.junit.Assert.*
import org.junit.Test

class WebUserMessageStyleTest {
    @Test fun everyAppearanceStylesTheUsersOwnMessagesOnPhones() {
        HermesWebAppearance.entries.forEach { look ->
            listOf(true, false).forEach { compact ->
                val css = look.stylesheet(compact)
                assertTrue(css.contains("aui_user-message-root"))
                assertTrue(css.contains("[data-hm-loop]"))
                assertEquals(css.count { it == '{' }, css.count { it == '}' })
            }
        }
    }

    @Test fun loopTaggingStaysInsideThePage() {
        val js = HermesWebAppearance.loopTagScript
        assertTrue(js.contains("data-hm-loop"))
        listOf("fetch(", "XMLHttpRequest", "sendBeacon", "WebSocket", "postMessage", "innerHTML")
            .forEach { assertFalse(it, js.contains(it)) }
    }
}
