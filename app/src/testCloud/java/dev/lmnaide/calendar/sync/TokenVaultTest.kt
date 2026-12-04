package dev.lmnaide.calendar.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenVaultTest {
    @Test
    fun aes256KeySizeIsConfigured() {
        assertEquals(256, TokenVault.AES256_KEY_BITS)
    }

    @Test
    fun encodeEnvelopeUsesV2PrefixAndDecodesToAes256Alias() {
        val encoded = TokenVault.encodeEnvelope("YWJjZGVm")
        assertTrue(encoded.startsWith(TokenVault.V2_PREFIX))
        val envelope = TokenVault.decodeEnvelope(encoded)
        assertEquals(TokenVault.AES256_ALIAS, envelope.alias)
        assertEquals("YWJjZGVm", envelope.payload)
    }

    @Test
    fun decodeEnvelopeRoutesLegacyCiphertextToLegacyAlias() {
        val envelope = TokenVault.decodeEnvelope("YWJjZGVm")
        assertEquals(TokenVault.LEGACY_ALIAS, envelope.alias)
        assertEquals("YWJjZGVm", envelope.payload)
    }
}
