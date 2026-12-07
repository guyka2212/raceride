package com.raceride.app.data.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.raceride.shared.sync.server.PairedClient
import com.raceride.shared.sync.server.PairingStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The computers this phone is paired with. The list (including each computer's secret key) is kept in
 * one file encrypted with AES-GCM under a non-exportable Android Keystore key, so copying the app's files
 * off the phone does not reveal the keys. If the Keystore key is lost (e.g. after a factory reset of the
 * lock screen), the file cannot be read and every computer simply has to pair again.
 */
class KeystorePairingStore(context: Context) : PairingStore {
    private val file = File(context.filesDir, "sync/pairings.bin")
    private val _clients = MutableStateFlow(load())
    val clients: StateFlow<List<PairedClient>> = _clients.asStateFlow()

    override fun find(clientId: String): PairedClient? = _clients.value.firstOrNull { it.clientId == clientId }

    @Synchronized
    override fun save(client: PairedClient) {
        _clients.value = (_clients.value.filter { it.clientId != client.clientId } + client).sortedBy { it.pairedAtMs }
        write(_clients.value)
    }

    @Synchronized
    override fun remove(clientId: String) {
        _clients.value = _clients.value.filter { it.clientId != clientId }
        write(_clients.value)
    }

    override fun all(): List<PairedClient> = _clients.value

    // ---------------------------------------------------------------- storage

    @Serializable
    private class Entry(val id: String, val name: String, val key: String, val pairedAt: Long, val lastSeen: Long)

    private val serializer = ListSerializer(Entry.serializer())

    private fun load(): List<PairedClient> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            val json = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
            Json.decodeFromString(serializer, json).map {
                PairedClient(it.id, it.name, Base64.decode(it.key, Base64.NO_WRAP), it.pairedAt, it.lastSeen)
            }
        }.getOrElse { emptyList() }
    }

    private fun write(list: List<PairedClient>) {
        val json = Json.encodeToString(serializer, list.map {
            Entry(it.clientId, it.clientName, Base64.encodeToString(it.masterKey, Base64.NO_WRAP), it.pairedAtMs, it.lastSeenMs)
        })
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(json.encodeToByteArray())
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "rrdf-sync-pairings"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
