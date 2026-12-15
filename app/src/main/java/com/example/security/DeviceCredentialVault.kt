package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface DeviceCredentialVault {
    fun load(): HostPairingConfig?
    fun save(config: HostPairingConfig)
    fun clear()
}

/**
 * Hardware-backed Android Keystore AES-256-GCM vault for Big Mac pairing and
 * individually revocable device tokens. Stored in noBackupFilesDir so secrets
 * never leave the device via cloud backup or device transfer, and never logged.
 */
class AndroidKeystoreCredentialVault(
    context: Context,
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : DeviceCredentialVault {

    private val vaultFile = File(context.noBackupFilesDir, VAULT_FILENAME)

    override fun load(): HostPairingConfig? {
        if (!vaultFile.isFile) return null
        return runCatching {
            val envelope = JSONObject(vaultFile.readText(StandardCharsets.UTF_8))
            val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
            val ciphertext = Base64.decode(envelope.getString("ct"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            val payload = JSONObject(plaintext)
            HostPairingConfig(
                host = payload.getString("host"),
                port = payload.getInt("port"),
                hostFingerprint = payload.getString("hostFingerprint"),
                deviceId = payload.optString("deviceId", "paired-device"),
                deviceName = payload.optString("deviceName", "Galaxy Device"),
                deviceToken = payload.getString("deviceToken")
            )
        }.getOrNull()
    }

    override fun save(config: HostPairingConfig) {
        val payload = JSONObject().apply {
            put("host", config.host)
            put("port", config.port)
            put("hostFingerprint", HostPairingConfig.normalizeFingerprint(config.hostFingerprint))
            put("deviceId", config.deviceId)
            put("deviceName", config.deviceName)
            put("deviceToken", config.deviceToken)
        }.toString().toByteArray(StandardCharsets.UTF_8)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val ciphertext = cipher.doFinal(payload)
        val envelope = JSONObject().apply {
            put("v", 1)
            put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }.toString()

        vaultFile.parentFile?.mkdirs()
        val temp = File(vaultFile.parentFile, "$VAULT_FILENAME.tmp")
        temp.writeText(envelope, StandardCharsets.UTF_8)
        if (!temp.renameTo(vaultFile)) {
            vaultFile.writeText(envelope, StandardCharsets.UTF_8)
            temp.delete()
        }
    }

    override fun clear() {
        if (vaultFile.exists()) {
            vaultFile.delete()
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "dex_vox_big_mac_device_key_v1"
        private const val VAULT_FILENAME = "dex_vox_keystore_vault.enc"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

class InMemoryCredentialVault(
    private var stored: HostPairingConfig? = null
) : DeviceCredentialVault {
    override fun load(): HostPairingConfig? = stored
    override fun save(config: HostPairingConfig) {
        stored = config
    }

    override fun clear() {
        stored = null
    }
}
