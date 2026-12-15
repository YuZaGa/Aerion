package com.yuman.aerion.ble

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Xiaomi V1 ("miwear-auth") key derivation and AES-CCM encryption helpers.
 * Ported from Gadgetbridge XiaomiAuthService.java (AGPL-3.0).
 */
object XiaomiCrypto {
    private val MIWEAR_AUTH_BYTES = "miwear-auth".toByteArray(Charsets.UTF_8)

    fun parseAuthKey(raw: String): ByteArray {
        val cleaned = raw.trim().removePrefix("0x").removePrefix("0X")
        require(cleaned.length == 32) { "Auth key must be 16 bytes (32 hex chars), got ${cleaned.length}" }
        return hexToBytes(cleaned)
    }

    fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            append("%02X".format(b))
        }
    }

    fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(input)
    }

    fun computeAuthStep3Hmac(
        secretKey: ByteArray,
        phoneNonce: ByteArray,
        watchNonce: ByteArray
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(phoneNonce + watchNonce, "HmacSHA256"))
        val hmacKeyBytes = mac.doFinal(secretKey)
        mac.init(SecretKeySpec(hmacKeyBytes, "HmacSHA256"))

        val output = ByteArray(64)
        var tmp = ByteArray(0)
        var counter: Byte = 1
        var offset = 0
        while (offset < output.size) {
            mac.update(tmp)
            mac.update(MIWEAR_AUTH_BYTES)
            mac.update(counter)
            tmp = mac.doFinal()
            val copyLen = minOf(tmp.size, output.size - offset)
            System.arraycopy(tmp, 0, output, offset, copyLen)
            offset += copyLen
            counter++
        }
        return output
    }

    fun encryptAesCcm(key: ByteArray, nonce: ByteArray, payload: ByteArray): ByteArray {
        val cipher = createCcmCipher(forEncrypt = true, key = key, macSizeBits = 32, nonce = nonce)
        val out = ByteArray(cipher.getOutputSize(payload.size))
        val outBytes = cipher.processBytes(payload, 0, payload.size, out, 0)
        cipher.doFinal(out, outBytes)
        return out
    }

    fun decryptAesCcm(
        key: ByteArray,
        nonce: ByteArray,
        encryptedPayload: ByteArray,
        checkMac: Boolean = true
    ): ByteArray {
        val macSizeBits = if (checkMac) 32 else 0
        val effectiveLen = if (checkMac) encryptedPayload.size else encryptedPayload.size - 4
        val cipher = createCcmCipher(forEncrypt = false, key = key, macSizeBits = macSizeBits, nonce = nonce)
        val decrypted = ByteArray(cipher.getOutputSize(effectiveLen))
        val processed = cipher.processBytes(encryptedPayload, 0, effectiveLen, decrypted, 0)
        cipher.doFinal(decrypted, processed)
        return decrypted
    }

    private fun createCcmCipher(
        forEncrypt: Boolean,
        key: ByteArray,
        macSizeBits: Int,
        nonce: ByteArray
    ): CCMBlockCipher {
        val aes = AESEngine()
        aes.init(forEncrypt, KeyParameter(key))
        return CCMBlockCipher(aes).apply {
            init(forEncrypt, AEADParameters(KeyParameter(key), macSizeBits, nonce, null))
        }
    }
}
