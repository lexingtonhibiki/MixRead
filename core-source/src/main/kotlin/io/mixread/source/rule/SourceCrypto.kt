package io.mixread.source.rule

import androidx.annotation.Keep
import cn.hutool.core.codec.Base64 as HutoolBase64
import java.io.InputStream
import java.nio.charset.Charset
import java.security.Key
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val HEX_CHARS = "0123456789abcdef"

fun ByteArray.toHexString(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        sb.append(HEX_CHARS[v ushr 4])
        sb.append(HEX_CHARS[v and 0x0F])
    }
    return sb.toString()
}

fun String.isHexString(): Boolean =
    isNotEmpty() && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

fun String.hexToByteArray(): ByteArray {
    val cleaned = trim()
    require(cleaned.length % 2 == 0) { "Hex input must contain an even number of characters" }
    return ByteArray(cleaned.length / 2) { index ->
        cleaned.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

fun ByteArray.toBase64NoWrap(): String = java.util.Base64.getEncoder().encodeToString(this)

/**
 * Tolerant Base64 decoding powered by Hutool (handles missing '=' padding, URL-safe
 * '-/_' alphabet, and embedded whitespace, matching Legado book-source expectations).
 */
fun String.base64ToByteArray(): ByteArray =
    HutoolBase64.decode(replace(Regex("\\s"), ""))

object SourceCrypto {

    fun digest(algorithm: String, data: ByteArray): ByteArray =
        MessageDigest.getInstance(algorithm).digest(data)

    fun digest(algorithm: String, input: InputStream): ByteArray {
        val md = MessageDigest.getInstance(algorithm)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) md.update(buffer, 0, read)
        }
        return md.digest()
    }

    fun hmac(algorithm: String, key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(algorithm)
        mac.init(SecretKeySpec(key, algorithm))
        return mac.doFinal(data)
    }

    fun md5Encode(str: String): String =
        digest("MD5", str.toByteArray(Charsets.UTF_8)).toHexString()

    fun md5Encode16(str: String): String =
        md5Encode(str).substring(8, 24)
}

@Keep
@Suppress("unused")
open class SymmetricCryptoCompat(
    private val algorithm: String,
    key: ByteArray?
) {
    private val transformation = if (algorithm.contains('/')) algorithm else "$algorithm/ECB/PKCS5Padding"
    private val keyAlgorithm = algorithm.substringBefore('/')
    private val secretKey = key?.let { SecretKeySpec(normalizedKey(it), keyAlgorithm) }
        ?: KeyGenerator.getInstance(keyAlgorithm).generateKey()
    private var iv: ByteArray? = null

    private fun normalizedKey(key: ByteArray): ByteArray = when {
        keyAlgorithm.equals("DES", true) && key.size > 8 -> key.copyOf(8)
        keyAlgorithm.equals("DESede", true) && key.size > 24 -> key.copyOf(24)
        else -> key
    }

    fun setIv(iv: ByteArray): SymmetricCryptoCompat {
        this.iv = iv.copyOf()
        return this
    }

    private fun cipher(mode: Int): Cipher {
        val localIv = this.iv
        return Cipher.getInstance(transformation).apply {
            if (localIv == null || transformation.contains("/ECB/", true)) {
                init(mode, secretKey)
            } else {
                init(mode, secretKey, IvParameterSpec(localIv))
            }
        }
    }

    fun encrypt(data: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE).doFinal(data)
    fun encrypt(data: String): ByteArray = encrypt(data.toByteArray(Charsets.UTF_8))
    fun encrypt(data: String, charset: String?): ByteArray =
        encrypt(data.toByteArray(charset?.let(Charset::forName) ?: Charsets.UTF_8))
    fun encrypt(data: String, charset: Charset?): ByteArray =
        encrypt(data.toByteArray(charset ?: Charsets.UTF_8))
    fun encrypt(data: InputStream): ByteArray = encrypt(data.readBytes())

    fun encryptBase64(data: ByteArray): String = encrypt(data).toBase64NoWrap()
    fun encryptBase64(data: String): String = encrypt(data).toBase64NoWrap()
    fun encryptBase64(data: String, charset: String?): String = encrypt(data, charset).toBase64NoWrap()
    fun encryptBase64(data: String, charset: Charset?): String = encrypt(data, charset).toBase64NoWrap()
    fun encryptBase64(data: InputStream): String = encrypt(data).toBase64NoWrap()

    fun encryptHex(data: ByteArray): String = encrypt(data).toHexString()
    fun encryptHex(data: String): String = encrypt(data).toHexString()
    fun encryptHex(data: String, charset: String?): String = encrypt(data, charset).toHexString()
    fun encryptHex(data: String, charset: Charset?): String = encrypt(data, charset).toHexString()
    fun encryptHex(data: InputStream): String = encrypt(data).toHexString()

    fun decrypt(data: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE).doFinal(data)
    fun decrypt(data: String): ByteArray {
        val bytes = if (data.isHexString() && data.length % 2 == 0) {
            data.hexToByteArray()
        } else {
            data.base64ToByteArray()
        }
        return decrypt(bytes)
    }
    fun decrypt(data: InputStream): ByteArray = decrypt(data.readBytes())

    fun decryptStr(data: ByteArray): String = String(decrypt(data), Charsets.UTF_8)
    fun decryptStr(data: ByteArray, charset: Charset): String = String(decrypt(data), charset)
    fun decryptStr(data: String): String = String(decrypt(data), Charsets.UTF_8)
    fun decryptStr(data: String, charset: Charset): String = String(decrypt(data), charset)
    fun decryptStr(data: InputStream): String = String(decrypt(data), Charsets.UTF_8)
    fun decryptStr(data: InputStream, charset: Charset): String = String(decrypt(data), charset)
}

@Keep
@Suppress("unused")
class AsymmetricCryptoCompat(private val algorithm: String) {

    private val transformation = if (algorithm.contains('/')) algorithm else "$algorithm/ECB/PKCS1Padding"
    private val keyAlgorithm = algorithm.substringBefore('/')
    private var privateKey: PrivateKey? = null
    private var publicKey: PublicKey? = null

    private fun ensureKeyPair() {
        if (privateKey != null && publicKey != null) return
        val generator = KeyPairGenerator.getInstance(keyAlgorithm)
        generator.initialize(2048)
        val pair = generator.generateKeyPair()
        privateKey = pair.private
        publicKey = pair.public
    }

    fun setPrivateKey(key: ByteArray): AsymmetricCryptoCompat {
        privateKey = KeyFactory.getInstance(keyAlgorithm).generatePrivate(PKCS8EncodedKeySpec(key))
        return this
    }

    fun setPrivateKey(key: String): AsymmetricCryptoCompat = setPrivateKey(decodeKey(key))

    fun setPublicKey(key: ByteArray): AsymmetricCryptoCompat {
        publicKey = KeyFactory.getInstance(keyAlgorithm).generatePublic(X509EncodedKeySpec(key))
        return this
    }

    fun setPublicKey(key: String): AsymmetricCryptoCompat = setPublicKey(decodeKey(key))

    private fun decodeKey(key: String): ByteArray {
        val stripped = key
            .replace(Regex("-----(BEGIN|END)[^-]+-----"), "")
            .replace(Regex("\\s"), "")
        return stripped.base64ToByteArray()
    }

    private fun selectKey(usePublicKey: Boolean?): Key {
        ensureKeyPair()
        return if (usePublicKey != false) {
            requireNotNull(publicKey) { "Public key is required" }
        } else {
            requireNotNull(privateKey) { "Private key is required" }
        }
    }

    private fun crypt(data: ByteArray, usePublicKey: Boolean?, mode: Int): ByteArray {
        val key = selectKey(usePublicKey)
        val cipher = Cipher.getInstance(transformation)
        cipher.init(mode, key)
        val blockSize = maxBlockSize(key, mode)
        if (blockSize <= 0 || data.size <= blockSize) {
            return cipher.doFinal(data)
        }
        val out = java.io.ByteArrayOutputStream()
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + blockSize, data.size)
            out.write(cipher.doFinal(data, offset, end - offset))
            offset = end
        }
        return out.toByteArray()
    }

    private fun maxBlockSize(key: Key, mode: Int): Int {
        val rsaKey = key as? RSAKey ?: return 0
        val keyBytes = rsaKey.modulus.bitLength() / 8
        return when {
            mode == Cipher.DECRYPT_MODE -> keyBytes
            transformation.contains("NoPadding", true) -> keyBytes
            transformation.contains("OAEP", true) -> keyBytes - 42
            else -> keyBytes - 11
        }
    }

    private fun decodeData(data: String): ByteArray =
        if (data.isHexString() && data.length % 2 == 0) {
            data.hexToByteArray()
        } else {
            data.base64ToByteArray()
        }

    @JvmOverloads
    fun decrypt(data: Any, usePublicKey: Boolean? = true): ByteArray = when (data) {
        is ByteArray -> crypt(data, usePublicKey, Cipher.DECRYPT_MODE)
        is String -> crypt(decodeData(data), usePublicKey, Cipher.DECRYPT_MODE)
        is InputStream -> crypt(data.readBytes(), usePublicKey, Cipher.DECRYPT_MODE)
        else -> throw IllegalArgumentException("Unexpected input type: ${data.javaClass}")
    }

    @JvmOverloads
    fun decryptStr(data: Any, usePublicKey: Boolean? = true): String =
        String(decrypt(data, usePublicKey), Charsets.UTF_8)

    @JvmOverloads
    fun encrypt(data: Any, usePublicKey: Boolean? = true): ByteArray = when (data) {
        is ByteArray -> crypt(data, usePublicKey, Cipher.ENCRYPT_MODE)
        is String -> crypt(data.toByteArray(Charsets.UTF_8), usePublicKey, Cipher.ENCRYPT_MODE)
        is InputStream -> crypt(data.readBytes(), usePublicKey, Cipher.ENCRYPT_MODE)
        else -> throw IllegalArgumentException("Unexpected input type: ${data.javaClass}")
    }

    @JvmOverloads
    fun encryptHex(data: Any, usePublicKey: Boolean? = true): String =
        encrypt(data, usePublicKey).toHexString()

    @JvmOverloads
    fun encryptBase64(data: Any, usePublicKey: Boolean? = true): String =
        encrypt(data, usePublicKey).toBase64NoWrap()

    @JvmOverloads
    fun decryptHex(data: String, usePublicKey: Boolean? = true): ByteArray =
        crypt(data.hexToByteArray(), usePublicKey, Cipher.DECRYPT_MODE)

    @JvmOverloads
    fun decryptBase64(data: String, usePublicKey: Boolean? = true): ByteArray =
        crypt(data.base64ToByteArray(), usePublicKey, Cipher.DECRYPT_MODE)
}

@Keep
@Suppress("unused")
class SignCompat(private val algorithm: String) {

    private val keyAlgorithm = algorithm.substringBefore('/').let { name ->
        val sep = name.lowercase().lastIndexOf("with")
        val keyName = if (sep >= 0) name.substring(sep + 4) else name
        if (keyName.equals("ECDSA", true)) "EC" else keyName
    }
    private var privateKey: PrivateKey? = null
    private var publicKey: PublicKey? = null

    fun setPrivateKey(key: ByteArray): SignCompat {
        privateKey = KeyFactory.getInstance(keyAlgorithm).generatePrivate(PKCS8EncodedKeySpec(key))
        return this
    }

    fun setPrivateKey(key: String): SignCompat = setPrivateKey(key.encodeToByteArray())

    fun setPublicKey(key: ByteArray): SignCompat {
        publicKey = KeyFactory.getInstance(keyAlgorithm).generatePublic(X509EncodedKeySpec(key))
        return this
    }

    fun setPublicKey(key: String): SignCompat = setPublicKey(key.encodeToByteArray())

    fun sign(data: ByteArray): ByteArray = Signature.getInstance(algorithm).run {
        initSign(requireNotNull(privateKey) { "Private key is required for signing" })
        update(data)
        sign()
    }

    fun sign(data: String): ByteArray = sign(data.toByteArray(Charsets.UTF_8))

    fun sign(data: InputStream): ByteArray {
        val signature = Signature.getInstance(algorithm)
        signature.initSign(requireNotNull(privateKey) { "Private key is required for signing" })
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = data.read(buffer)
            if (read < 0) break
            if (read > 0) signature.update(buffer, 0, read)
        }
        return signature.sign()
    }

    fun signHex(data: ByteArray): String = sign(data).toHexString()
    fun signHex(data: String): String = sign(data).toHexString()
    fun signHex(data: InputStream): String = sign(data).toHexString()

    fun verify(data: ByteArray, signature: ByteArray): Boolean = Signature.getInstance(algorithm).run {
        initVerify(requireNotNull(publicKey) { "Public key is required for verification" })
        update(data)
        verify(signature)
    }
}
