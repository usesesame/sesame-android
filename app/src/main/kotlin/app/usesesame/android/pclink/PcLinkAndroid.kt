package app.usesesame.android.pclink

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.X509ExtendedKeyManager
import java.net.Socket
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

object PcLinkAliases {
    const val STORE: String = "sesame-pc-link-store-v1"
    const val SIGNING_PREFIX: String = "sesame-pc-signing-"
}

class AndroidPcLinkCipher : PcLinkCipher {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    override fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray {
        val key = ensureKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val iv = cipher.iv
        if (iv.size != IV_BYTES) throw PcLinkCipherException(PcLinkBrokenReason.Tampered)
        val encrypted = cipher.doFinal(plaintext)
        return iv + encrypted
    }

    override fun decrypt(ciphertext: ByteArray, aad: ByteArray): ByteArray {
        if (!keyStore.containsAlias(PcLinkAliases.STORE)) {
            throw PcLinkCipherException(PcLinkBrokenReason.MissingKey)
        }
        val key = try {
            keyStore.getKey(PcLinkAliases.STORE, null) as? SecretKey
                ?: throw PcLinkCipherException(PcLinkBrokenReason.MissingKey)
        } catch (error: Exception) {
            throw PcLinkCipherException(PcLinkBrokenReason.InvalidatedKey, error)
        }
        if (ciphertext.size <= IV_BYTES) throw PcLinkCipherException(PcLinkBrokenReason.Tampered)
        val iv = ciphertext.copyOfRange(0, IV_BYTES)
        val body = ciphertext.copyOfRange(IV_BYTES, ciphertext.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            return cipher.doFinal(body)
        } catch (error: Exception) {
            throw PcLinkCipherException(PcLinkBrokenReason.Tampered, error)
        } finally {
            iv.fill(0)
            body.fill(0)
        }
    }

    fun hasKey(): Boolean = keyStore.containsAlias(PcLinkAliases.STORE)

    fun deleteKey(): Boolean {
        if (keyStore.containsAlias(PcLinkAliases.STORE)) keyStore.deleteEntry(PcLinkAliases.STORE)
        return !keyStore.containsAlias(PcLinkAliases.STORE)
    }

    private fun ensureKey(): SecretKey {
        if (keyStore.containsAlias(PcLinkAliases.STORE)) {
            return try {
                keyStore.getKey(PcLinkAliases.STORE, null) as? SecretKey
                    ?: throw PcLinkCipherException(PcLinkBrokenReason.InvalidatedKey)
            } catch (error: PcLinkCipherException) {
                throw error
            } catch (error: Exception) {
                throw PcLinkCipherException(PcLinkBrokenReason.InvalidatedKey, error)
            }
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                PcLinkAliases.STORE,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}

class AndroidPcLinkKeys(
    private val cipher: AndroidPcLinkCipher = AndroidPcLinkCipher(),
) : PcLinkKeys, PcClientCertificateSource {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    override fun ensureSigningKey(alias: String) {
        require(alias.startsWith(PcLinkAliases.SIGNING_PREFIX))
        if (keyStore.containsAlias(alias)) return
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        generator.generateKeyPair()
    }

    override fun hasSigningKey(alias: String): Boolean =
        keyStore.containsAlias(alias) && keyStore.getKey(alias, null) is PrivateKey

    override fun hasAnySigningKey(): Boolean =
        keyStore.aliases().toList().any { it.startsWith(PcLinkAliases.SIGNING_PREFIX) }

    override fun publicPoint(alias: String): ByteArray {
        val certificate = keyStore.getCertificate(alias) ?: throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
        val publicKey = certificate.publicKey as? ECPublicKey
            ?: throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
        return sec1(publicKey)
    }

    override fun deleteSigningKey(alias: String): Boolean {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        return !keyStore.containsAlias(alias)
    }

    override fun deleteAllSigningKeys(): Boolean {
        keyStore.aliases().toList()
            .filter { it.startsWith(PcLinkAliases.SIGNING_PREFIX) }
            .forEach { runCatching { keyStore.deleteEntry(it) } }
        return keyStore.aliases().toList().none { it.startsWith(PcLinkAliases.SIGNING_PREFIX) }
    }

    override fun deleteStoreKey(): Boolean = cipher.deleteKey()

    override fun keyManager(alias: String, caCertificate: String, leafCertificate: String): X509ExtendedKeyManager {
        val privateKey = keyStore.getKey(alias, null) as? PrivateKey
            ?: throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
        val factory = CertificateFactory.getInstance("X.509")
        val leaf = factory.generateCertificate(
            ByteArrayInputStream(PcWire.decodeCertificate(leafCertificate)),
        ) as X509Certificate
        val ca = factory.generateCertificate(
            ByteArrayInputStream(PcWire.decodeCertificate(caCertificate)),
        ) as X509Certificate
        return PcClientKeyManager(alias, privateKey, leaf, ca)
    }

    fun signingKeyCanSign(alias: String): Boolean = runCatching {
        val privateKey = keyStore.getKey(alias, null) as? PrivateKey ?: return false
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        signature.update(byteArrayOf(1))
        signature.sign()
        true
    }.getOrDefault(false)

    private fun sec1(publicKey: ECPublicKey): ByteArray {
        val x = p256Coordinate(publicKey.w.affineX)
        val y = p256Coordinate(publicKey.w.affineY)
        return ByteArray(65).also {
            it[0] = 0x04
            x.copyInto(it, 1)
            y.copyInto(it, 33)
        }
    }

}

private class PcClientKeyManager(
    private val alias: String,
    private val privateKey: PrivateKey,
    private val leaf: X509Certificate,
    private val ca: X509Certificate,
) : X509ExtendedKeyManager() {
    private val chain: Array<X509Certificate> = arrayOf(leaf, ca)

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? =
        if (matches(keyType)) alias else null

    override fun chooseEngineClientAlias(
        keyType: Array<out String>?,
        issuers: Array<out java.security.Principal>?,
        engine: SSLEngine?,
    ): String? = if (matches(keyType)) alias else null

    override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? =
        if (matches(arrayOf(keyType ?: ""))) arrayOf(alias) else null

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
        if (alias == this.alias) chain.copyOf() else null

    override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == this.alias) privateKey else null

    override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = null

    override fun chooseEngineServerAlias(
        keyType: String?,
        issuers: Array<out java.security.Principal>?,
        engine: SSLEngine?,
    ): String? = null

    private fun matches(keyTypes: Array<out String>?): Boolean =
        keyTypes?.any { it.contains("EC", ignoreCase = true) || it.contains("ECDSA", ignoreCase = true) } == true
}

class PcPinnedTrustManager(expectedPin: String) : X509ExtendedTrustManager() {
    private val expected = decodeHex(expectedPin)

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("client certificates are not accepted")

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
        throw CertificateException("client certificates are not accepted")

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
        throw CertificateException("client certificates are not accepted")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = verify(chain)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = verify(chain)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = verify(chain)

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun verify(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("no server certificate")
        leaf.checkValidity()
        val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        if (!MessageDigest.isEqual(actual, expected)) {
            throw PcPinMismatchException()
        }
    }

    private fun decodeHex(value: String): ByteArray {
        if (value.length != 64) throw IllegalArgumentException("pin")
        return ByteArray(32) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}

object PcIssuedChainValidator {
    private const val CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"

    fun validate(
        caCertificate: String,
        leafCertificate: String,
        expectedPublicPoint: ByteArray,
        now: Long,
    ) {
        try {
            validateChain(caCertificate, leafCertificate, expectedPublicPoint, now)
        } catch (error: PcLinkException) {
            throw error
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed, error)
        }
    }

    private fun validateChain(
        caCertificate: String,
        leafCertificate: String,
        expectedPublicPoint: ByteArray,
        now: Long,
    ) {
        val factory = CertificateFactory.getInstance("X.509")
        val leaf = factory.generateCertificate(
            ByteArrayInputStream(PcWire.decodeCertificate(leafCertificate)),
        ) as X509Certificate
        val ca = factory.generateCertificate(
            ByteArrayInputStream(PcWire.decodeCertificate(caCertificate)),
        ) as X509Certificate
        val date = Date(now)
        leaf.checkValidity(date)
        ca.checkValidity(date)
        if (leaf.issuerX500Principal != ca.subjectX500Principal) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed)
        }
        if (ca.basicConstraints < 0) throw PcLinkException(PcLinkErrorKind.TlsFailed)
        val caUsage = ca.keyUsage
        if (caUsage == null || caUsage.size <= 5 || !caUsage[5]) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed)
        }
        val leafUsage = leaf.keyUsage
        if (leafUsage == null || leafUsage.isEmpty() || !leafUsage[0]) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed)
        }
        val extended = leaf.extendedKeyUsage
        if (extended == null || CLIENT_AUTH !in extended) throw PcLinkException(PcLinkErrorKind.TlsFailed)
        if (leaf.basicConstraints != -1) throw PcLinkException(PcLinkErrorKind.TlsFailed)
        try {
            leaf.verify(ca.publicKey)
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed, error)
        }
        val publicKey = leaf.publicKey as? ECPublicKey
            ?: throw PcLinkException(PcLinkErrorKind.TlsFailed)
        val point = sec1(publicKey)
        if (!MessageDigest.isEqual(point, expectedPublicPoint)) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed)
        }
    }

    private fun sec1(publicKey: ECPublicKey): ByteArray {
        val x = p256Coordinate(publicKey.w.affineX)
        val y = p256Coordinate(publicKey.w.affineY)
        return ByteArray(65).also {
            it[0] = 0x04
            x.copyInto(it, 1)
            y.copyInto(it, 33)
        }
    }

}
