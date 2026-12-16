package com.doxiva.core.data.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    @Test
    fun `pbkdf2 pin hashing verifies correct pin and rejects wrong pin`() {
        val salt = PinHasher.generateSalt()
        val hash = PinHasher.hashPin("2580", salt)

        assertTrue(PinHasher.verifyPin("2580", salt, hash))
        assertFalse(PinHasher.verifyPin("2581", salt, hash))
        assertFalse(PinHasher.verifyPin("0000", salt, hash))
    }

    @Test
    fun `different salts produce different hashes for same pin`() {
        val saltA = PinHasher.generateSalt()
        val saltB = PinHasher.generateSalt()
        val hashA = PinHasher.hashPin("1234", saltA)
        val hashB = PinHasher.hashPin("1234", saltB)

        assertFalse(hashA.contentEquals(hashB))
        assertTrue(PinHasher.verifyPin("1234", saltA, hashA))
        assertTrue(PinHasher.verifyPin("1234", saltB, hashB))
    }
}
