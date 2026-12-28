package com.amatchstudio.code.aiclient

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EndpointPolicyTest {
    @Test
    fun plainHttpIsOnlyForThisDeviceAndTheLocalNetwork() {
        listOf("http://127.0.0.1:11434/v1", "http://localhost:1234", "http://192.168.1.20:8080/v1", "http://10.0.0.2", "http://172.20.1.1", "http://pc.local/v1", "http://[::1]:80", "https://api.exemplo.com/v1")
            .forEach { assertNull(EndpointPolicy.problemWith(it), it) }
        listOf("http://api.exemplo.com/v1", "http://8.8.8.8", "http://172.32.0.1", "http://192.169.0.1", "http://10.exemplo.com", "http://localhost.exemplo.com", "http://127.0.0.1@mau.com", "ftp://127.0.0.1", "", "api.exemplo.com")
            .forEach { assertNotNull(EndpointPolicy.problemWith(it), it) }
    }

    @Test
    fun onlyLocalModelsMayGoWithoutAKey() {
        assertTrue(EndpointPolicy.isLocalEndpoint("http://127.0.0.1:11434/v1"))
        assertFalse(EndpointPolicy.isLocalEndpoint("https://api.exemplo.com"))
    }
}
