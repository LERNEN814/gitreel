package dev.gitreel.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TokenCipher {
  fun encrypt(plain: ByteArray): ByteArray
  fun decrypt(cipher: ByteArray): ByteArray
}

class AndroidKeystoreTokenCipher(
  private val alias: String = "gitreel_github_token_aes_gcm",
) : TokenCipher {

  private fun getOrCreateKey(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val existing = ks.getKey(alias, null) as? SecretKey
    if (existing != null) return existing
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    val spec = KeyGenParameterSpec.Builder(
      alias,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    gen.init(spec)
    return gen.generateKey()
  }

  override fun encrypt(plain: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    val body = cipher.doFinal(plain)
    return ByteArray(1 + iv.size + body.size).apply {
      this[0] = iv.size.toByte()
      iv.copyInto(this, destinationOffset = 1)
      body.copyInto(this, destinationOffset = 1 + iv.size)
    }
  }

  override fun decrypt(cipher: ByteArray): ByteArray {
    require(cipher.size > 2) { "Malformed ciphertext" }
    val ivLen = cipher[0].toInt() and 0xFF
    require(cipher.size > 1 + ivLen) { "Malformed IV" }
    val iv = cipher.copyOfRange(1, 1 + ivLen)
    val body = cipher.copyOfRange(1 + ivLen, cipher.size)
    val dec = Cipher.getInstance("AES/GCM/NoPadding")
    dec.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
    return dec.doFinal(body)
  }
}

class KeystoreTokenStore(
  private val readRaw: (String) -> String?,
  private val writeRaw: (String, String?) -> Unit,
  private val cipher: TokenCipher,
) {
  companion object {
    private const val KEY_TOKEN = "enc_token"
    private const val KEY_METHOD = "auth_method"
    private const val KEY_LOGIN = "user_login"
    private const val KEY_AVATAR = "user_avatar"
    private const val KEY_BYOK_API = "enc_byok_api_key"

    fun create(context: Context): KeystoreTokenStore {
      val prefs = context.applicationContext.getSharedPreferences("gitreel_auth_secure", Context.MODE_PRIVATE)
      return KeystoreTokenStore(
        readRaw = { k -> prefs.getString(k, null) },
        writeRaw = { k, v ->
          prefs.edit().apply {
            if (v == null) remove(k) else putString(k, v)
          }.apply()
        },
        cipher = AndroidKeystoreTokenCipher(),
      )
    }
  }

  fun saveToken(token: String, authMethod: String, login: String? = null, avatarUrl: String? = null) {
    val encrypted = cipher.encrypt(token.toByteArray(Charsets.UTF_8))
    val encoded = Base64.getEncoder().encodeToString(encrypted)
    writeRaw(KEY_TOKEN, encoded)
    writeRaw(KEY_METHOD, authMethod)
    if (login != null) writeRaw(KEY_LOGIN, login)
    if (avatarUrl != null) writeRaw(KEY_AVATAR, avatarUrl)
  }

  fun readToken(): String? {
    val encoded = readRaw(KEY_TOKEN) ?: return null
    return runCatching {
      val bytes = Base64.getDecoder().decode(encoded)
      String(cipher.decrypt(bytes), Charsets.UTF_8)
    }.getOrNull()
  }

  fun readAuthMethod(): String? = readRaw(KEY_METHOD)
  fun readCachedLogin(): String? = readRaw(KEY_LOGIN)
  fun readCachedAvatar(): String? = readRaw(KEY_AVATAR)

  fun clear() {
    writeRaw(KEY_TOKEN, null)
    writeRaw(KEY_METHOD, null)
    writeRaw(KEY_LOGIN, null)
    writeRaw(KEY_AVATAR, null)
  }

  fun saveByokApiKey(apiKey: String) {
    val clean = apiKey.trim()
    if (clean.isEmpty()) {
      writeRaw(KEY_BYOK_API, null)
      return
    }
    val encrypted = cipher.encrypt(clean.toByteArray(Charsets.UTF_8))
    writeRaw(KEY_BYOK_API, Base64.getEncoder().encodeToString(encrypted))
  }

  fun readByokApiKey(): String? {
    val encoded = readRaw(KEY_BYOK_API) ?: return null
    return runCatching {
      val bytes = Base64.getDecoder().decode(encoded)
      String(cipher.decrypt(bytes), Charsets.UTF_8)
    }.getOrNull()
  }
}
