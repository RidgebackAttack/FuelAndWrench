package de.spritbuch.app

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** Totmannschaltung im Festeinbau: startet die App neu, wenn das Gerät sie beendet hat – und nur dann. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FixedWatchTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val alarms get() = shadowOf(ctx.getSystemService(AlarmManager::class.java))
    private fun startedServices() = generateSequence { shadowOf(ctx as Application).nextStartedService }.map { it.component!!.shortClassName }.toList()

    @Before fun fixed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        Prefs(ctx).fixedVehicle = "v1"
        ObdPrefs.setAdapter(ctx, "v1", "00:1D:A5:00:00:01")
        startedServices()
    }

    @Test fun oneAlarmIsPushedAhead() {
        val w = FixedWatch(ctx)
        w.push()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val first = alarms.scheduledAlarms.single()
        assertEquals("weckt das Gerät nicht", AlarmManager.ELAPSED_REALTIME, first.type)
        assertEquals(10_000L, first.triggerAtMs - SystemClock.elapsedRealtime())
        SystemClock.sleep(3_000)
        w.push()
        // Ersetzt den vorigen, es sammeln sich keine an
        assertEquals(10_000L, alarms.scheduledAlarms.single().triggerAtMs - SystemClock.elapsedRealtime())
        w.cancel()
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun startsAgainOnlyWhenDead() {
        FixedWatchReceiver().onReceive(ctx, Intent())
        assertEquals(listOf(".FixedInstallService"), startedServices())
        assertEquals("falls auch dieser Start scheitert", 1, alarms.scheduledAlarms.size)

        val service = Robolectric.buildService(FixedInstallService::class.java, Intent()).create().startCommand(0, 1)
        startedServices()
        FixedWatchReceiver().onReceive(ctx, Intent())
        assertTrue("läuft schon", startedServices().isEmpty())

        // Festeinbau ausgeschaltet: Dienst und Wecker enden
        Prefs(ctx).fixedVehicle = ""
        service.destroy()
        assertFalse(FixedInstallService.alive)
        assertNull(alarms.peekNextScheduledAlarm())
        FixedWatchReceiver().onReceive(ctx, Intent())
        assertTrue(startedServices().isEmpty())
    }

    @Test fun repeatedRestartsSlowDown() {
        val now = 3_600_000L
        assertEquals(10_000L, FixedWatch.waitMs(emptyList(), now))
        assertEquals(10_000L, FixedWatch.waitMs((1..4).map { now - it * 20_000 }, now))
        assertEquals(300_000L, FixedWatch.waitMs((1..5).map { now - it * 20_000 }, now))
        assertEquals("zehn Minuten später wieder normal", 10_000L, FixedWatch.waitMs((1..5).map { now - it * 20_000 }, now + 600_000))
        assertEquals("Zeiten von vor dem Hochfahren zählen nicht", 10_000L, FixedWatch.waitMs((1..5).map { now + it }, now))
    }
}
