package com.halley.mobile

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundWorkTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun eachSlotIsClaimedOnlyOnce() {
        val settings = AppSettings(context)
        assertTrue(settings.claimSlot("halley_slot_2026-12-10_sabah"))
        assertFalse(settings.claimSlot("halley_slot_2026-12-10_sabah"))
        assertTrue(AppSettings(context).claimSlot("halley_portfolio_2026-12-10_1005"))
        // Old claims roll off; the list never grows without bound.
        repeat(80) { settings.claimSlot("s$it") }
        assertTrue(settings.claimSlot("halley_slot_2026-12-10_sabah"))
    }

    @Test
    fun slotAlarmIsSetAndCancelled() {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val at = System.currentTimeMillis() + 60_000L
        BackgroundAlarms.set(context, BackgroundAlarms.KIND_SCAN, "halley_slot_x_sabah", "açılış öncesi", at)
        BackgroundAlarms.set(context, BackgroundAlarms.KIND_SCAN, "halley_slot_x_ogle", "gün ortası", at + 1000)
        val shadow = shadowOf(manager)
        assertEquals(1, shadow.scheduledAlarms.size) // one pending alarm per kind, replaced
        val next = shadow.nextScheduledAlarm
        assertNotNull(next)
        assertEquals(at + 1000, next!!.triggerAtTime)
        BackgroundAlarms.cancelAll(context)
        assertNull(shadow.nextScheduledAlarm)
    }
}
