package io.mixread.source.rule

import android.webkit.JavascriptInterface
import androidx.annotation.Keep

/**
 * Book-source JS crypto & digest extension APIs backed by Hutool Base64 and JCA.
 * Zero dependency on android.util.Base64 so pure JVM unit tests run natively.
 */
@Keep
@Suppress("unused")
interface JsEncodeUtils {

    @JavascriptInterface
    fun md5Encode(str: String): String = SourceCrypto.md5Encode(str)

    @JavascriptInterface
    fun md5Encode16(str: String): String = SourceCrypto.md5Encode16(str)

    @JavascriptInterface
    fun createSymmetricCrypto(
        transformation: String,
        key: ByteArray?,
        iv: ByteArray?
    ): SymmetricCryptoCompat {
        val crypto = SymmetricCryptoCompat(transformation, key)
        return if (iv != null && iv.isNotEmpty()) crypto.setIv(iv) else crypto
    }

    @JavascriptInterface
    fun createSymmetricCrypto(transformation: String, key: ByteArray): SymmetricCryptoCompat =
        createSymmetricCrypto(transformation, key, null)

    @JavascriptInterface
    fun createSymmetricCrypto(transformation: String, key: String): SymmetricCryptoCompat =
        createSymmetricCrypto(transformation, key, null)

    @JavascriptInterface
    fun createSymmetricCrypto(
        transformation: String,
        key: String,
        iv: String?
    ): SymmetricCryptoCompat = createSymmetricCrypto(
        transformation,
        key.encodeToByteArray(),
        iv?.encodeToByteArray()
    )

    @JavascriptInterface
    fun createAsymmetricCrypto(transformation: String): AsymmetricCryptoCompat =
        AsymmetricCryptoCompat(transformation)

    @JavascriptInterface
    fun createSign(algorithm: String): SignCompat = SignCompat(algorithm)

    @JavascriptInterface
    fun aesDecodeToByteArray(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? = createSymmetricCrypto(transformation, key, iv).decrypt(str)

    @JavascriptInterface
    fun aesDecodeToString(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).decryptStr(str)

    @JavascriptInterface
    fun aesDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto(
        "AES/$mode/$padding",
        SourceTextUtils.base64DecodeToByteArray(key),
        SourceTextUtils.base64DecodeToByteArray(iv)
    ).decryptStr(data)

    @JavascriptInterface
    fun aesBase64DecodeToByteArray(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? = createSymmetricCrypto(transformation, key, iv).decrypt(str)

    @JavascriptInterface
    fun aesBase64DecodeToString(
        str: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).decryptStr(str)

    @JavascriptInterface
    fun aesEncodeToByteArray(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? = createSymmetricCrypto(transformation, key, iv).encrypt(data)

    @JavascriptInterface
    fun aesEncodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = String(createSymmetricCrypto(transformation, key, iv).encrypt(data), Charsets.UTF_8)

    @JavascriptInterface
    fun aesEncodeToBase64ByteArray(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): ByteArray? = createSymmetricCrypto(transformation, key, iv).encryptBase64(data).toByteArray()

    @JavascriptInterface
    fun aesEncodeToBase64String(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).encryptBase64(data)

    @JavascriptInterface
    fun aesEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto("AES/$mode/$padding", key, iv).encryptBase64(data)

    @JavascriptInterface
    fun desDecodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).decryptStr(data)

    @JavascriptInterface
    fun desBase64DecodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).decryptStr(data)

    @JavascriptInterface
    fun desEncodeToString(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = String(createSymmetricCrypto(transformation, key, iv).encrypt(data), Charsets.UTF_8)

    @JavascriptInterface
    fun desEncodeToBase64String(
        data: String,
        key: String,
        transformation: String,
        iv: String
    ): String? = createSymmetricCrypto(transformation, key, iv).encryptBase64(data)

    @JavascriptInterface
    fun tripleDESDecodeStr(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto("DESede/$mode/$padding", key, iv).decryptStr(data)

    @JavascriptInterface
    fun tripleDESDecodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto(
        "DESede/$mode/$padding",
        SourceTextUtils.base64DecodeToByteArray(key),
        iv.encodeToByteArray()
    ).decryptStr(data)

    @JavascriptInterface
    fun tripleDESEncodeBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto("DESede/$mode/$padding", key, iv).encryptBase64(data)

    @JavascriptInterface
    fun tripleDESEncodeArgsBase64Str(
        data: String,
        key: String,
        mode: String,
        padding: String,
        iv: String
    ): String? = createSymmetricCrypto(
        "DESede/$mode/$padding",
        SourceTextUtils.base64DecodeToByteArray(key),
        iv.encodeToByteArray()
    ).encryptBase64(data)

    @JavascriptInterface
    fun digestHex(data: String, algorithm: String): String =
        SourceCrypto.digest(algorithm, data.toByteArray(Charsets.UTF_8)).toHexString()

    @JavascriptInterface
    fun digestBase64Str(data: String, algorithm: String): String =
        SourceCrypto.digest(algorithm, data.toByteArray(Charsets.UTF_8)).toBase64NoWrap()

    @Suppress("FunctionName")
    @JavascriptInterface
    fun HMacHex(data: String, algorithm: String, key: String): String =
        SourceCrypto.hmac(algorithm, key.toByteArray(Charsets.UTF_8), data.toByteArray(Charsets.UTF_8)).toHexString()

    @Suppress("FunctionName")
    @JavascriptInterface
    fun HMacBase64(data: String, algorithm: String, key: String): String =
        SourceCrypto.hmac(algorithm, key.toByteArray(Charsets.UTF_8), data.toByteArray(Charsets.UTF_8)).toBase64NoWrap()
}
