package com.gofermail.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerTest {
    @Test
    fun normalizesAnHttpsServerAddress() {
        assertEquals("https://gofer.example", Server.fromInput(" Gofer.Example ")?.origin.toString())
        assertEquals("https://gofer.example", Server.fromInput("https://gofer.example:443/")?.origin.toString())
        assertEquals("https://gofer.example:8443", Server.fromInput("https://gofer.example:8443")?.origin.toString())
        assertEquals("https://[2001:db8::2]:8443", Server.fromInput("[2001:db8::2]:8443")?.origin.toString())
    }

    @Test
    fun rejectsInsecureOrAmbiguousServerAddresses() {
        listOf("", "http://gofer.example", "file:///test", "https://u@gofer.example",
            "https://gofer.example?x", "https://gofer.example/#x", "https://gofer.example/mail",
            "https://gofer.example:99999", "https://gofer.example\\@other.example").forEach {
            assertNull(it, Server.fromInput(it))
        }
    }

    @Test
    fun opensOnlySameOriginNotificationAndNavigationTargets() {
        val server = Server.fromInput("https://gofer.example")!!
        assertEquals("https://gofer.example/mail?folder=1#message",
            server.page("/mail?folder=1#message").toString())
        assertEquals("https://gofer.example:443/mail", server.page("https://gofer.example:443/mail").toString())
        listOf("//other.example/mail", "https://other.example", "https://gofer.example:8443/mail",
            "https://login@gofer.example", "http://gofer.example", "javascript:alert(0)",
            "https://gofer.example%2f.other.example", "/\\other.example").forEach {
            assertNull(it, server.page(it))
        }
    }
}
