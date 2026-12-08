package tech.zakomi.zakdroid.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority
import tech.zakomi.zakdroid.remote.pairing.PairingAuthority.Result

class PairingAuthorityTest {
    private var now = 1_000L
    private val authority = PairingAuthority(clock = { now })

    @Test
    fun tokenCannotBeUsedTwice() {
        val token = authority.credentials().token
        assertEquals(Result.OK, authority.verifyToken(token))
        assertEquals(Result.USED, authority.verifyToken(token))
        assertNotEquals(token.toList(), authority.credentials().token.toList())
    }

    @Test
    fun expiredTokenIsRefused() {
        val token = authority.credentials().token
        now += PairingAuthority.LIFETIME_MS + 1
        assertEquals(Result.EXPIRED, authority.verifyToken(token))
        // A fresh pair was issued and works.
        assertEquals(Result.OK, authority.verifyToken(authority.credentials().token))
    }

    @Test
    fun threeWrongCodesRegenerate() {
        val code = authority.credentials().code
        assertEquals(Result.WRONG, authority.verifyCode("AAAAAAAA"))
        assertEquals(Result.WRONG, authority.verifyCode("AAAAAAAB"))
        assertEquals(Result.WRONG_RENEWED, authority.verifyCode("AAAAAAAC"))
        assertNotEquals(code, authority.credentials().code)
        assertEquals(Result.WRONG, authority.verifyCode(code))
    }

    @Test
    fun codeIgnoresCaseSpacesAndDashes() {
        val code = authority.credentials().code
        val typed = code.lowercase().chunked(4).joinToString(" - ")
        assertEquals(Result.OK, authority.verifyCode(typed))
    }

    @Test
    fun usingTheCodeAlsoConsumesTheToken() {
        val credentials = authority.credentials()
        assertEquals(Result.OK, authority.verifyCode(credentials.code))
        assertNotEquals(Result.OK, authority.verifyToken(credentials.token))
    }
}
