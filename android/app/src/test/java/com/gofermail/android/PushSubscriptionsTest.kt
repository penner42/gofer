package com.gofermail.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PushSubscriptionsTest {
    @Test
    fun bindsDeliveryToTheSignInCookieOnly() {
        val signedIn = sessionFingerprint("gofer_session=fixture-session-one")
        assertNotEquals("fixture-session-one", signedIn)
        assertEquals(signedIn, sessionFingerprint("region=de; gofer_session=fixture-session-one; language=en"))
        assertNotEquals(signedIn, sessionFingerprint("gofer_session=fixture-session-two"))
        assertNotEquals(signedIn, sessionFingerprint("region=de"))
        assertEquals("", sessionFingerprint("other_gofer_session=fixture-session-one; gofer_session="))
    }
}
