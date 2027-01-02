package uk.co.travelmesh.app

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    private fun route(a: MainActivity, u: String): Boolean {
        val m = MainActivity::class.java.getDeclaredMethod("route", Uri::class.java); m.isAccessible = true
        return m.invoke(a, Uri.parse(u)) as Boolean
    }
    @Test fun keepsOwnPagesAndSendsOthersOut() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(false, route(a, "https://travelmesh.co.uk/app/?from=WOK"))
        assertEquals(true, route(a, "https://www.google.com/maps/dir/?api=1"))
        val ext = shadowOf(a).nextStartedActivity; assertNotNull(ext); assertEquals("www.google.com", ext.data?.host)
        assertEquals(true, route(a, "intent://remind?t=1#Intent;scheme=travelmesh;package=uk.co.travelmesh.app;end"))
        val own = shadowOf(a).nextStartedActivity; assertNotNull(own); assertEquals("travelmesh", own.data?.scheme); assertEquals("uk.co.travelmesh.app", own.`package`)
    }
}
