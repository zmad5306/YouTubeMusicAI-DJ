package com.aidj.ytm.core.datastore

import android.content.Context
import android.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

@Singleton
class TinkSecretCipher @Inject constructor(
    @ApplicationContext context: Context,
) : SecretCipher {

    private val aead: Aead by lazy {
        AeadConfig.register()
        val keysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, PREF_FILE_NAME)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(plaintext: String): String {
        val bytes = aead.encrypt(plaintext.toByteArray(Charsets.UTF_8), ASSOCIATED_DATA)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertext: String): String? =
        runCatching {
            val raw = Base64.decode(ciphertext, Base64.NO_WRAP)
            aead.decrypt(raw, ASSOCIATED_DATA).toString(Charsets.UTF_8)
        }.getOrNull()

    private companion object {
        const val KEYSET_NAME = "ai_dj_master_keyset"
        const val PREF_FILE_NAME = "ai_dj_tink_keyset_prefs"
        const val MASTER_KEY_URI = "android-keystore://ai_dj_master_key"
        val ASSOCIATED_DATA = "com.aidj.ytm.secrets.v1".toByteArray(Charsets.UTF_8)
    }
}
