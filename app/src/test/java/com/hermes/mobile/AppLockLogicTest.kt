package com.hermes.mobile

import com.hermes.mobile.ui.AppLockLogic
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockLogicTest {

    @Test
    fun relocksOnlyAfterGraceWhenEnabledAndAuthenticated() {
        assertFalse(AppLockLogic.shouldRelock(true, true, 1_000L, 1_000L + AppLockLogic.GRACE_MS - 1))
        assertTrue(AppLockLogic.shouldRelock(true, true, 1_000L, 1_000L + AppLockLogic.GRACE_MS))
        assertTrue(AppLockLogic.shouldRelock(true, true, 1_000L, 1_000L + AppLockLogic.GRACE_MS + 5_000))
    }

    @Test
    fun doesNotRelockWhenDisabledOrAlreadyLockedOrNoStopTimestamp() {
        assertFalse(AppLockLogic.shouldRelock(false, true, 1_000L, 1_000_000L))
        assertFalse(AppLockLogic.shouldRelock(true, false, 1_000L, 1_000_000L))
        assertFalse(AppLockLogic.shouldRelock(true, true, -1L, 1_000_000L))
    }

    @Test
    fun autoPromptOnlyForLockedSecureEnabledApp() {
        assertTrue(AppLockLogic.shouldAutoPrompt(true, false, true, false, false))
        assertFalse(AppLockLogic.shouldAutoPrompt(false, false, true, false, false))
        assertFalse(AppLockLogic.shouldAutoPrompt(true, true, true, false, false))
        assertFalse(AppLockLogic.shouldAutoPrompt(true, false, false, false, false))
        assertFalse(AppLockLogic.shouldAutoPrompt(true, false, true, true, false))
        assertFalse(AppLockLogic.shouldAutoPrompt(true, false, true, false, true))
    }
}
