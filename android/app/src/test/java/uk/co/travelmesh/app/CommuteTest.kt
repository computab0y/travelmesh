package uk.co.travelmesh.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CommuteTest {
    @Test fun minsUntilWraps() {
        assertEquals(30, Commute.minsUntil(7, 30, 8, 0))
        assertEquals(1430, Commute.minsUntil(8, 10, 8, 0))
        assertEquals(60, Commute.minsUntil(23, 30, 0, 30))
    }
    @Test fun problemsSkipGoodService() {
        val j = """[{"id":"jubilee","name":"Jubilee","lineStatuses":[{"statusSeverity":10,"statusSeverityDescription":"Good Service"}]},
          {"id":"south-western-railway","name":"South Western Railway","lineStatuses":[{"statusSeverity":6,"statusSeverityDescription":"Severe Delays","reason":"SOUTH WESTERN RAILWAY: Signal failure at Woking."}]}]"""
        val p = Commute.problems(j)
        assertEquals(1, p.size)
        assertEquals("South Western Railway: Severe Delays – Signal failure at Woking.", p[0])
    }
}
