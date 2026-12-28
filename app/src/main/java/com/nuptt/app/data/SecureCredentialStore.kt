package com.nuptt.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedAccountEntry(
    val username: String,
    val password: String,
    val lastUsedAtMs: Long = System.currentTimeMillis()
)

data class AccountVaultPayload(
    val version: Int = 2,
    val activeUsername: String? = null,
    val accounts: List<SavedAccountEntry> = emptyList()
)

/**
 * Pure JSON v2 serialization/deserialization helpers for multi-account vaults (unit-testable on JVM).
 */
object AccountVaultCodec {
    fun encode(payload: AccountVaultPayload): String {
        val arr = JSONArray()
        for (entry in payload.accounts) {
            arr.put(
                JSONObject().apply {
                    put("username", entry.username)
                    put("password", entry.password)
                    put("lastUsedAtMs", entry.lastUsedAtMs)
                }
            )
        }
        return JSONObject().apply {
            put("version", payload.version)
            put("activeUsername", payload.activeUsername ?: JSONObject.NULL)
            put("accounts", arr)
        }.toString()
    }

    fun decode(rawJson: String): AccountVaultPayload {
        val obj = JSONObject(rawJson)
        val version = obj.optInt("version", 2)
        val active = if (obj.isNull("activeUsername")) null else obj.optString("activeUsername").takeIf { it.isNotBlank() }
        val arr = obj.optJSONArray("accounts") ?: JSONArray()
        val accounts = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val u = item.optString("username").trim()
                val p = item.optString("password")
                if (u.isNotEmpty() && p.isNotEmpty()) {
                    add(SavedAccountEntry(u, p, item.optLong("lastUsedAtMs", 0L)))
                }
            }
        }
        return AccountVaultPayload(version = version, activeUsername = active, accounts = accounts)
    }

    fun upsertAccount(
        payload: AccountVaultPayload,
        username: String,
        password: String,
        nowMs: Long = System.currentTimeMillis()
    ): AccountVaultPayload {
        val cleanUser = username.trim()
        val remaining = payload.accounts.filterNot { it.username.equals(cleanUser, ignoreCase = true) }
        val updated = listOf(SavedAccountEntry(cleanUser, password, nowMs)) + remaining
        return AccountVaultPayload(
            version = 2,
            activeUsername = cleanUser,
            accounts = updated
        )
    }

    fun deactivateOnly(payload: AccountVaultPayload): AccountVaultPayload {
        return payload.copy(activeUsername = null)
    }

    fun removeAccount(payload: AccountVaultPayload, username: String): AccountVaultPayload {
        val remaining = payload.accounts.filterNot { it.username.equals(username.trim(), ignoreCase = true) }
        val nextActive = if (payload.activeUsername?.equals(username.trim(), ignoreCase = true) == true) {
            null
        } else {
            payload.activeUsername
        }
        return AccountVaultPayload(version = 2, activeUsername = nextActive, accounts = remaining)
    }
}

/**
 * Hardware-backed AndroidKeyStore (AES-256-GCM) multi-account credential store.
 * - Keeps saved accounts encrypted on device only (`allowBackup="false"` in AndroidManifest).
 * - Supports one-click account switching and `deactivateOnly` logout.
 * - Recovers safely from invalidated keys / corrupted ciphertext without crashing or sending ciphertext to PTT.
 */
class SecureCredentialStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "nuptt_secure_vault_v2"
        private const val KEY_VAULT_CIPHER = "vault_aes_gcm_v2"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "nuptt_vault_master_key_v2"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SEPARATOR = ":"
    }

    fun loadVault(): AccountVaultPayload {
        val encoded = prefs.getString(KEY_VAULT_CIPHER, null) ?: return AccountVaultPayload()
        return runCatching {
            val plaintext = decrypt(encoded)
            AccountVaultCodec.decode(plaintext)
        }.getOrElse {
            // Safely reset unreadable ciphertext so the app never sends garbage to PTT
            clearAll()
            AccountVaultPayload()
        }
    }

    fun getActiveAccount(): SavedAccountEntry? {
        val vault = loadVault()
        val active = vault.activeUsername ?: return null
        return vault.accounts.firstOrNull { it.username.equals(active, ignoreCase = true) }
    }

    fun saveAccount(username: String, password: String) {
        val updated = AccountVaultCodec.upsertAccount(loadVault(), username, password)
        persistVault(updated)
    }

    fun switchActiveAccount(username: String): SavedAccountEntry? {
        val vault = loadVault()
        val target = vault.accounts.firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }
            ?: return null
        val updated = AccountVaultCodec.upsertAccount(vault, target.username, target.password)
        persistVault(updated)
        return target
    }

    /**
     * Logs out the current session while keeping saved accounts in Keystore for quick re-login.
     */
    fun deactivateCurrentAccount() {
        val updated = AccountVaultCodec.deactivateOnly(loadVault())
        persistVault(updated)
    }

    fun removeAccount(username: String) {
        val updated = AccountVaultCodec.removeAccount(loadVault(), username)
        persistVault(updated)
    }

    fun clearAll() {
        prefs.edit().remove(KEY_VAULT_CIPHER).apply()
    }

    private fun persistVault(payload: AccountVaultPayload) {
        val json = AccountVaultCodec.encode(payload)
        val encrypted = runCatching { encrypt(json) }.getOrNull() ?: return
        prefs.edit().putString(KEY_VAULT_CIPHER, encrypted).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        return "$ivB64$IV_SEPARATOR$ctB64"
    }

    private fun decrypt(encoded: String): String {
        val sepIdx = encoded.indexOf(IV_SEPARATOR)
        require(sepIdx > 0) { "Invalid ciphertext format" }
        val iv = Base64.decode(encoded.substring(0, sepIdx), Base64.NO_WRAP)
        val ct = Base64.decode(encoded.substring(sepIdx + 1), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }
}
