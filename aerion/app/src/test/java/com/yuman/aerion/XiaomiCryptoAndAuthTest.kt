package com.yuman.aerion

import com.google.protobuf.ByteString
import com.yuman.aerion.ble.XiaomiAuthSession
import com.yuman.aerion.ble.XiaomiCrypto
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Auth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class XiaomiCryptoAndAuthTest {
    private val testKey = XiaomiCrypto.parseAuthKey("0x00112233445566778899AABBCCDDEEFF")

    @Test
    fun parseAuthKey_acceptsWithAndWithout0xPrefix() {
        val withPrefix = XiaomiCrypto.parseAuthKey("0x00112233445566778899AABBCCDDEEFF")
        val withoutPrefix = XiaomiCrypto.parseAuthKey("00112233445566778899aabbccddeeff")
        assertArrayEquals(withPrefix, withoutPrefix)
        assertEquals(16, withPrefix.size)
    }

    @Test
    fun aesCcm_encryptDecryptRoundTrip() {
        val nonce = ByteArray(12) { it.toByte() }
        val payload = "hello redmi watch 2 lite".toByteArray(Charsets.UTF_8)

        val encrypted = XiaomiCrypto.encryptAesCcm(testKey, nonce, payload)
        val decrypted = XiaomiCrypto.decryptAesCcm(testKey, nonce, encrypted, checkMac = true)

        assertArrayEquals(payload, decrypted)
    }

    @Test
    fun authSession_acceptsValidWatchNonceAndRejectsBadHmac() {
        val phoneNonce = ByteArray(16) { (it + 1).toByte() }
        val watchNonce = ByteArray(16) { (it + 0x21).toByte() }

        val session = XiaomiAuthSession(testKey, phoneNonce = phoneNonce)
        val step1 = session.buildStep1NonceCommand()
        assertEquals(XiaomiAuthSession.COMMAND_TYPE, step1.type)
        assertEquals(XiaomiAuthSession.CMD_NONCE, step1.subtype)
        assertArrayEquals(phoneNonce, step1.auth.appVerify.nonce.toByteArray())

        // Compute the watch's expected HMAC using the same HKDF derivation
        val derived = XiaomiCrypto.computeAuthStep3Hmac(testKey, phoneNonce, watchNonce)
        val watchDecKey = derived.copyOfRange(0, 16)
        val validHmac = XiaomiCrypto.hmacSha256(watchDecKey, watchNonce + phoneNonce)

        val validVerify = Auth.DeviceVerify.newBuilder()
            .setNonce(ByteString.copyFrom(watchNonce))
            .setHmac(ByteString.copyFrom(validHmac))
            .build()

        val step2 = session.handleWatchNonce(
            deviceVerify = validVerify,
            phoneApiLevel = 33,
            phoneName = "TestPhone",
            region = "IN"
        )
        assertNotNull(step2)
        assertEquals(XiaomiAuthSession.CMD_AUTH, step2!!.subtype)

        // Tampered HMAC must be rejected
        val badVerify = validVerify.toBuilder()
            .setHmac(ByteString.copyFrom(ByteArray(32) { 0x5A }))
            .build()
        assertNull(
            session.handleWatchNonce(
                deviceVerify = badVerify,
                phoneApiLevel = 33,
                phoneName = "TestPhone",
                region = "IN"
            )
        )
    }
}
