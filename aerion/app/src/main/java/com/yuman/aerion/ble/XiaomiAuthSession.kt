package com.yuman.aerion.ble

import android.os.Build
import com.google.protobuf.ByteString
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Account
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Auth
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.CompanionDevice
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Locale

/**
 * Stateful Xiaomi V1 encrypted auth handshake session.
 * Ported from Gadgetbridge XiaomiAuthService.java (AGPL-3.0).
 */
class XiaomiAuthSession(
    private val secretKey: ByteArray,
    private val phoneNonce: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
    private val checkDecryptionMac: Boolean = true
) {
    init {
        require(secretKey.size == 16) { "Secret key must be 16 bytes" }
        require(phoneNonce.size == 16) { "Phone nonce must be 16 bytes" }
    }

    private val encryptionKey = ByteArray(16)
    private val decryptionKey = ByteArray(16)
    private val encryptionNonce = ByteArray(4)
    private val decryptionNonce = ByteArray(4)

    var isEncryptionInitialized: Boolean = false
        private set

    fun buildStep1NonceCommand(deviceId: String = ""): XiaomiProto.Command {
        val appVerify = Auth.AppVerify.newBuilder()
            .setNonce(ByteString.copyFrom(phoneNonce))
            .apply {
                if (deviceId.isNotEmpty()) {
                    setDeviceId(deviceId)
                }
            }
            .build()

        return XiaomiProto.Command.newBuilder()
            .setType(COMMAND_TYPE)
            .setSubtype(CMD_NONCE)
            .setAuth(Account.newBuilder().setAppVerify(appVerify).build())
            .build()
    }

    /**
     * Verifies the watch's nonce/HMAC, derives session keys, and returns the step-2
     * [CMD_AUTH] command to send back — or null if the HMAC does not match (wrong auth key).
     */
    fun handleWatchNonce(
        deviceVerify: Auth.DeviceVerify,
        phoneApiLevel: Int = Build.VERSION.SDK_INT,
        phoneName: String = Build.MODEL ?: "Android",
        region: String = Locale.getDefault().language.take(2).uppercase(Locale.ROOT)
    ): XiaomiProto.Command? {
        val watchNonce = deviceVerify.nonce.toByteArray()
        val derived = XiaomiCrypto.computeAuthStep3Hmac(secretKey, phoneNonce, watchNonce)

        System.arraycopy(derived, 0, decryptionKey, 0, 16)
        System.arraycopy(derived, 16, encryptionKey, 0, 16)
        System.arraycopy(derived, 32, decryptionNonce, 0, 4)
        System.arraycopy(derived, 36, encryptionNonce, 0, 4)

        val expectedWatchHmac = XiaomiCrypto.hmacSha256(decryptionKey, watchNonce + phoneNonce)
        if (!expectedWatchHmac.contentEquals(deviceVerify.hmac.toByteArray())) {
            return null
        }

        val companionDevice = CompanionDevice.newBuilder()
            .setUnknown1(0)
            .setPhoneApiLevel(phoneApiLevel.toFloat())
            .setPhoneName(phoneName)
            .setUnknown3(224)
            .setRegion(region)
            .build()

        val encryptedNonces = XiaomiCrypto.hmacSha256(encryptionKey, phoneNonce + watchNonce)
        val encryptedDeviceInfo = encrypt(companionDevice.toByteArray(), sequence = 0)

        val appConfirm = Auth.AppConfirm.newBuilder()
            .setEncryptedNonces(ByteString.copyFrom(encryptedNonces))
            .setEncryptedDeviceInfo(ByteString.copyFrom(encryptedDeviceInfo))
            .build()

        return XiaomiProto.Command.newBuilder()
            .setType(COMMAND_TYPE)
            .setSubtype(CMD_AUTH)
            .setAuth(Account.newBuilder().setAppConfirm(appConfirm).build())
            .build()
    }

    fun markAuthenticated() {
        isEncryptionInitialized = true
    }

    fun encrypt(payload: ByteArray, sequence: Int): ByteArray {
        val packetNonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put(encryptionNonce)
            .putInt(0)
            .putInt(sequence)
            .array()
        return XiaomiCrypto.encryptAesCcm(encryptionKey, packetNonce, payload)
    }

    fun decrypt(encryptedPayload: ByteArray): ByteArray {
        val packetNonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put(decryptionNonce)
            .putInt(0)
            .putInt(0)
            .array()
        return XiaomiCrypto.decryptAesCcm(decryptionKey, packetNonce, encryptedPayload, checkDecryptionMac)
    }

    companion object {
        const val COMMAND_TYPE = 1
        const val CMD_NONCE = 26
        const val CMD_AUTH = 27
    }
}
