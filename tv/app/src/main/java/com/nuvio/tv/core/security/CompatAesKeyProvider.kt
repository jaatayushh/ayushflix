package com.nuvio.tv.core.security

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

internal object CompatAesKeyProvider {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val LEGACY_PREFS_NAME = "nuvio_legacy_keystore_keys"
    private const val LEGACY_RSA_TRANSFORMATION = "RSA/ECB/PKCS1Padding"
    private const val AES_KEY_BYTES = 32
    private val legacyLock = Any()

    fun getOrCreateAesGcmKey(context: Context, alias: String): SecretKey {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getOrCreateApi23AesGcmKey(alias)
        } else {
            getOrCreateLegacyAesKey(context.applicationContext, alias)
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun getOrCreateApi23AesGcmKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    @Suppress("DEPRECATION")
    private fun getOrCreateLegacyAesKey(context: Context, alias: String): SecretKey = synchronized(legacyLock) {
        val prefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val wrappedPrefKey = "wrapped.$alias"
        val rawPrefKey = "raw.$alias"

        prefs.getString(wrappedPrefKey, null)?.let { encoded ->
            runCatching {
                val entry = getOrCreateLegacyRsaEntry(context, "$alias.rsa_wrap")
                val cipher = Cipher.getInstance(LEGACY_RSA_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, entry.privateKey)
                val keyBytes = cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP))
                return@synchronized SecretKeySpec(keyBytes, "AES")
            }
        }
        prefs.getString(rawPrefKey, null)?.let { encoded ->
            val keyBytes = Base64.decode(encoded, Base64.NO_WRAP)
            return@synchronized SecretKeySpec(keyBytes, "AES")
        }

        val rawKey = ByteArray(AES_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val wrapped = runCatching {
            val entry = getOrCreateLegacyRsaEntry(context, "$alias.rsa_wrap")
            val cipher = Cipher.getInstance(LEGACY_RSA_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, entry.certificate.publicKey)
            Base64.encodeToString(cipher.doFinal(rawKey), Base64.NO_WRAP)
        }.getOrNull()

        val editor = prefs.edit()
        if (wrapped != null) {
            editor.putString(wrappedPrefKey, wrapped).remove(rawPrefKey)
        } else {
            editor.putString(rawPrefKey, Base64.encodeToString(rawKey, Base64.NO_WRAP))
        }
        editor.commit()
        SecretKeySpec(rawKey, "AES")
    }

    @Suppress("DEPRECATION")
    private fun getOrCreateLegacyRsaEntry(context: Context, rsaAlias: String): KeyStore.PrivateKeyEntry {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getEntry(rsaAlias, null) as? KeyStore.PrivateKeyEntry)?.let { return it }

        val start = Calendar.getInstance()
        val end = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
        val spec = KeyPairGeneratorSpec.Builder(context)
            .setAlias(rsaAlias)
            .setSubject(X500Principal("CN=$rsaAlias"))
            .setSerialNumber(BigInteger.ONE)
            .setStartDate(start.time)
            .setEndDate(end.time)
            .build()
        KeyPairGenerator.getInstance("RSA", KEYSTORE_PROVIDER).apply {
            initialize(spec)
            generateKeyPair()
        }
        return keyStore.getEntry(rsaAlias, null) as KeyStore.PrivateKeyEntry
    }
}
