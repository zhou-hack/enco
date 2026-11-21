package xyz.her3.enco.device.stage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class WirelessAdbIdentity(
    val key: PrivateKey,
    val certificate: Certificate,
) {
    companion object {
        private const val KEY_ALIAS = "enco_wireless_adb_identity"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        @Synchronized
        fun load(context: Context): WirelessAdbIdentity {
            val file = AtomicFile(File(context.noBackupFilesDir, "wireless_adb_identity"))
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (file.baseFile.exists()) {
                val wrapping = keys.getKey(KEY_ALIAS, null) as SecretKey
                val encrypted = file.readFully()
                require(encrypted.size > 12)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, wrapping, GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
                return DataInputStream(ByteArrayInputStream(cipher.doFinal(encrypted, 12, encrypted.size - 12))).use {
                    val keyLength = it.readInt()
                    require(keyLength in 1..4096)
                    val rawKey = ByteArray(keyLength).also(it::readFully)
                    val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(rawKey))
                    WirelessAdbIdentity(key, CertificateFactory.getInstance("X.509").generateCertificate(it))
                }
            }
            val wrapping =
                (keys.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                    init(
                        KeyGenParameterSpec
                            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build(),
                    )
                    generateKey()
                }
            val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=enco")
            val now = System.currentTimeMillis()
            val holder =
                JcaX509v3CertificateBuilder(
                    name,
                    BigInteger(128, SecureRandom()).setBit(127),
                    Date(now - 86_400_000L),
                    Date(now + 315_360_000_000L),
                    name,
                    rsa.public,
                ).build(JcaContentSignerBuilder("SHA256withRSA").build(rsa.private))
            val certificate = JcaX509CertificateConverter().getCertificate(holder)
            val encoded = ByteArrayOutputStream()
            DataOutputStream(encoded).use {
                val rawKey = rsa.private.encoded
                it.writeInt(rawKey.size)
                it.write(rawKey)
                it.write(certificate.encoded)
            }
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrapping) }
            check(cipher.iv.size == 12)
            val encrypted = cipher.iv + cipher.doFinal(encoded.toByteArray())
            val stream = file.startWrite()
            try {
                stream.write(encrypted)
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
            return WirelessAdbIdentity(rsa.private, certificate)
        }
    }
}
