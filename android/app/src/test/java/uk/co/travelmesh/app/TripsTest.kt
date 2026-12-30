package uk.co.travelmesh.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TripsTest {
    @Test fun daysAndTimes() {
        val t = java.util.Calendar.getInstance().apply { set(2026, 11, 31, 18, 0, 0) }.timeInMillis
        assertEquals("18:00", Trips.hm(t)); assertTrue(Trips.day(t).startsWith("Thu 31 Dec"))
    }
}
