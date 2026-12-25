package de.spritbuch.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExitReasonsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun ended(reason: Int) = shadowOf(ctx.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(ctx.packageName, 1, reason, 0)

    @Test fun updateIsNoProblem() {
        ended(ApplicationExitInfo.REASON_PACKAGE_UPDATED)
        assertNull(ExitReasons.last(ctx))
    }

    @Test fun cleaningUpIsAWarning() {
        ended(ApplicationExitInfo.REASON_OTHER)
        assertEquals(false, ExitReasons.last(ctx)?.failed)
    }

    @Test fun crashIsAnError() {
        ended(ApplicationExitInfo.REASON_CRASH)
        assertEquals(true, ExitReasons.last(ctx)?.failed)
    }
}
