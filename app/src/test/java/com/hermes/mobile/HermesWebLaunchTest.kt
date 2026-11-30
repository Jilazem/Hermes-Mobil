package com.hermes.mobile

import android.app.Application
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=Application::class)
class HermesWebLaunchTest {
    @Test fun launchFromApplicationContextHasRequiredTaskFlag(){
        val context=RuntimeEnvironment.getApplication()
        context.startActivity(HermesWebAppActivity.intent(context))
        val started=shadowOf(context).nextStartedActivity
        assertEquals(HermesWebAppActivity::class.java.name,started.component?.className)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
