package app.usesesame.android.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidSyncDeviceCipher(
    private val alias: String = ALIAS,
) : SyncDeviceCipher {
    private val keyStore: KeyStore by lazy {
        try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: IOException) {
            throw SyncProtectionException.Unavailable(error)
        }
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val key = ensureKey()
        val cipher = try {
            Cipher.getInstance(TRANSFORMATION)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw SyncProtectionException.Unavailable(error)
        }
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } catch (error: InvalidKeyException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw mapProvider(error)
        }
        val iv = cipher.iv ?: throw SyncProtectionException.Unavailable()
        if (iv.size != IV_BYTES) throw SyncProtectionException.Malformed()
        val encrypted = try {
            cipher.doFinal(plaintext)
        } catch (error: InvalidKeyException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw mapProvider(error)
        }
        return iv + encrypted
    }

    override fun decrypt(payload: ByteArray): ByteArray {
        if (payload.size < IV_BYTES + TAG_BYTES) throw SyncProtectionException.Malformed()
        val key = loadKey()
        val iv = payload.copyOfRange(0, IV_BYTES)
        val body = payload.copyOfRange(IV_BYTES, payload.size)
        try {
            val cipher = try {
                Cipher.getInstance(TRANSFORMATION)
            } catch (error: GeneralSecurityException) {
                throw SyncProtectionException.Unavailable(error)
            }
            try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            } catch (error: InvalidKeyException) {
                throw SyncProtectionException.KeyInvalidated(error)
            } catch (error: InvalidAlgorithmParameterException) {
                throw SyncProtectionException.Malformed()
            } catch (error: GeneralSecurityException) {
                throw SyncProtectionException.Unavailable(error)
            } catch (error: ProviderException) {
                throw mapProvider(error)
            }
            return cipher.doFinal(body)
        } catch (error: AEADBadTagException) {
            throw SyncProtectionException.Tampered(error)
        } catch (error: BadPaddingException) {
            throw SyncProtectionException.Tampered(error)
        } catch (error: IllegalBlockSizeException) {
            throw SyncProtectionException.Tampered(error)
        } catch (error: InvalidKeyException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw mapProvider(error)
        } finally {
            iv.fill(0)
            body.fill(0)
        }
    }

    override fun ensureAvailable() {
        loadKey()
    }

    override fun deleteKey(): Boolean {
        try {
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
            return !keyStore.containsAlias(alias)
        } catch (error: KeyStoreException) {
            throw SyncProtectionException.Unavailable(error)
        }
    }

    private fun ensureKey(): SecretKey {
        if (containsKey()) return loadKey()
        return try {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    .setRandomizedEncryptionRequired(true)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            generator.generateKey()
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw SyncProtectionException.Unavailable(error)
        }
    }

    private fun loadKey(): SecretKey {
        if (!containsKey()) throw SyncProtectionException.KeyInvalidated()
        val key = try {
            keyStore.getKey(alias, null) as? SecretKey ?: throw SyncProtectionException.KeyInvalidated()
        } catch (error: SyncProtectionException) {
            throw error
        } catch (error: UnrecoverableKeyException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: KeyPermanentlyInvalidatedException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw SyncProtectionException.Unavailable(error)
        }
        try {
            Cipher.getInstance(TRANSFORMATION).init(Cipher.ENCRYPT_MODE, key)
        } catch (error: InvalidKeyException) {
            throw SyncProtectionException.KeyInvalidated(error)
        } catch (error: GeneralSecurityException) {
            throw SyncProtectionException.Unavailable(error)
        } catch (error: ProviderException) {
            throw mapProvider(error)
        }
        return key
    }

    private fun containsKey(): Boolean =
        try {
            keyStore.containsAlias(alias)
        } catch (error: KeyStoreException) {
            throw SyncProtectionException.Unavailable(error)
        }

    private fun mapProvider(error: ProviderException): SyncProtectionException =
        if (error.causeChain().any { it is KeyPermanentlyInvalidatedException }) {
            SyncProtectionException.KeyInvalidated(error)
        } else {
            SyncProtectionException.Unavailable(error)
        }

    companion object {
        const val ALIAS: String = "sesame-sync-device-v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private const val KEY_BITS = 256
    }
}

private fun Throwable.causeChain(): Sequence<Throwable> = generateSequence(this) { it.cause }
