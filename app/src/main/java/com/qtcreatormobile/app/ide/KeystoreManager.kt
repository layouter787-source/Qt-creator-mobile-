package com.qtcreatormobile.app.ide

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qtcreatormobile.app.ai.KeyCipher
import com.qtcreatormobile.buildengine.KeystoreCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.UUID

data class KeystoreEntry(
    val id: String,
    val name: String,
    val file: File,
    val alias: String,
    /** Password that opens the keystore container. */
    val password: String,
    /** Password of the private key. Imported keystores are normalized to PKCS12. */
    val keyPassword: String = password,
)

/** Regras de validação dos dados de um keystore (sem Android, fácil de testar). */
object KeystoreRules {
    private val ALIAS = Regex("[A-Za-z0-9_.-]{1,40}")

    fun validateAlias(alias: String): String? =
        if (ALIAS.matches(alias)) null else "O alias deve ter de 1 a 40 letras, números, '.', '_' ou '-'."

    fun validatePassword(password: String): String? =
        if (password.length >= 6) null else "A senha precisa ter pelo menos 6 caracteres."

    /** Remove caracteres que quebram um Distinguished Name (X.500). */
    fun cleanDnValue(value: String): String = value.filter { it.isLetterOrDigit() || it.isWhitespace() || it in "._-" }.trim()

    fun distinguishedName(commonName: String, organization: String, country: String): String =
        buildList {
            add("CN=${cleanDnValue(commonName)}")
            cleanDnValue(organization).takeIf { it.isNotEmpty() }?.let { add("O=$it") }
            cleanDnValue(country).takeIf { it.length == 2 }?.let { add("C=${it.uppercase()}") }
        }.joinToString(", ")
}

/** Lista de keystores guardados no aparelho. As senhas ficam cifradas pelo Android Keystore. */
class KeystoreStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("keystores", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "keystores").apply { mkdirs() }

    fun fileFor(id: String) = File(dir, "$id.keystore")

    fun list(): List<KeystoreEntry> = try {
        val array = JSONArray(prefs.getString("items", "[]"))
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val id = o.getString("id")
            val file = fileFor(id)
            if (!file.isFile) null else {
                val storePassword = KeyCipher.decrypt(o.optString("pw", ""))
                val keyPassword = KeyCipher.decrypt(o.optString("kp", o.optString("pw", "")))
                KeystoreEntry(id, o.getString("name"), file, o.getString("alias"), storePassword, keyPassword)
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(items: List<KeystoreEntry>) {
        val array = JSONArray()
        items.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("alias", e.alias)
                    .put("pw", KeyCipher.encrypt(e.password))
                    .put("kp", KeyCipher.encrypt(e.keyPassword)),
            )
        }
        prefs.edit().putString("items", array.toString()).apply()
    }

    var selectedId: String?
        get() = prefs.getString("selected", null)
        set(value) { prefs.edit().putString("selected", value).apply() }

    fun add(entry: KeystoreEntry) {
        save(list() + entry)
        if (selectedId == null || list().none { it.id == selectedId }) selectedId = entry.id
    }

    fun remove(id: String) {
        fileFor(id).delete()
        save(list().filterNot { it.id == id })
        if (selectedId == id) selectedId = list().firstOrNull()?.id
    }

    /** Chave escolhida para o build Release (ou null se não houver nenhuma). */
    fun selectedSpec(): SigningSpec? {
        val items = list()
        val entry = items.firstOrNull { it.id == selectedId } ?: items.firstOrNull() ?: return null
        return SigningSpec(entry.file, entry.password, entry.alias, entry.keyPassword)
    }
}

data class KeystoreUiState(
    val items: List<KeystoreEntry> = emptyList(),
    val selectedId: String? = null,
    val busy: Boolean = false,
    val details: String? = null,
)

class KeystoreViewModel(application: Application) : AndroidViewModel(application) {
    private val store = KeystoreStore(application)
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<KeystoreUiState> = _state.asStateFlow()

    private fun snapshot(busy: Boolean = false, details: String? = null): KeystoreUiState {
        val items = store.list()
        return KeystoreUiState(
            items,
            store.selectedId?.takeIf { id -> items.any { it.id == id } } ?: items.firstOrNull()?.id,
            busy,
            details,
        )
    }

    fun select(id: String) {
        store.selectedId = id
        _state.value = snapshot()
    }

    fun delete(id: String) {
        store.remove(id)
        _state.value = snapshot()
    }

    fun dismissDetails() {
        _state.update { it.copy(details = null) }
    }

    /** Cria uma chave RSA e o certificado PKCS12 em processo Java, sem executar keytool. */
    fun create(
        name: String,
        alias: String,
        password: String,
        commonName: String,
        organization: String,
        country: String,
        years: Int,
        onResult: (String?) -> Unit,
    ) {
        val problem = when {
            name.isBlank() -> "Informe um nome para o keystore."
            commonName.isBlank() -> "Informe o nome do titular (CN)."
            country.isNotBlank() && !country.matches(Regex("[A-Za-z]{2}")) -> "O país deve usar o código de duas letras (por exemplo, AO)."
            else -> KeystoreRules.validateAlias(alias) ?: KeystoreRules.validatePassword(password)
        }
        if (problem != null) {
            onResult(problem)
            return
        }

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val id = UUID.randomUUID().toString()
                val file = store.fileFor(id)
                try {
                    val result = KeystoreCrypto.create(
                        file.toPath(),
                        password,
                        alias,
                        commonName.trim(),
                        organization.trim(),
                        country.trim(),
                        years,
                        2048,
                    )
                    if (!result.succeeded || !file.isFile) {
                        file.delete()
                        "Falha ao criar o keystore: ${result.message}"
                    } else {
                        store.add(KeystoreEntry(id, name.trim(), file, alias, password, result.keyPassword ?: password))
                        null
                    }
                } catch (e: Exception) {
                    file.delete()
                    "Falha ao criar o keystore: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            _state.value = snapshot()
            onResult(error)
        }
    }

    /** Importa JKS ou PKCS12 e converte uma cópia para PKCS12 compatível com o assinador do Android. */
    fun import(
        uri: Uri,
        name: String,
        alias: String,
        password: String,
        keyPassword: String = password,
        onResult: (String?) -> Unit,
    ) {
        val problem = when {
            name.isBlank() -> "Informe um nome para o keystore."
            password.isEmpty() -> "Informe a senha do keystore."
            keyPassword.isEmpty() -> "Informe a senha da chave privada."
            else -> null
        }
        if (problem != null) {
            onResult(problem)
            return
        }

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val id = UUID.randomUUID().toString()
                val file = store.fileFor(id)
                val temporary = try {
                    File.createTempFile("keystore-import-", ".source", file.parentFile)
                } catch (e: Exception) {
                    _state.value = snapshot()
                    return@withContext "Não foi possível preparar a importação: ${e.message}"
                }

                try {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: return@withContext "Não foi possível abrir o ficheiro escolhido."
                    input.use { source -> temporary.outputStream().use { source.copyTo(it) } }

                    val validation = KeystoreCrypto.validate(temporary.toPath(), password, keyPassword)
                    if (!validation.valid) {
                        return@withContext "Keystore inválido: ${validation.error ?: "senha, alias ou formato incorreto."}"
                    }
                    val requestedAlias = alias.trim()
                    val selectedAlias = validation.aliases.firstOrNull { it.equals(requestedAlias, ignoreCase = true) }
                        ?: if (requestedAlias.isBlank()) validation.aliases.first() else null
                    if (selectedAlias == null) {
                        return@withContext "Alias '$requestedAlias' não encontrado. Disponíveis: ${validation.aliases.joinToString()}."
                    }

                    val imported = KeystoreCrypto.copyForSigning(
                        temporary.toPath(), file.toPath(), password, selectedAlias, keyPassword,
                    )
                    if (!imported.succeeded) {
                        file.delete()
                        "Falha ao importar: ${imported.message}"
                    } else {
                        // A conversão usa a senha do armazenamento para proteger também a chave no novo PKCS12.
                        store.add(KeystoreEntry(id, name.trim(), file, selectedAlias, password, imported.keyPassword ?: password))
                        null
                    }
                } catch (e: Exception) {
                    file.delete()
                    "Falha ao importar: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    temporary.delete()
                }
            }
            _state.value = snapshot()
            onResult(error)
        }
    }

    /** Mostra titular, validade e impressões digitais (SHA-1/SHA-256) da chave. */
    fun describe(entry: KeystoreEntry) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                val info = KeystoreCrypto.inspect(
                    entry.file.toPath(), entry.password, entry.alias, entry.keyPassword,
                )
                if (info == null) {
                    val validation = KeystoreCrypto.validate(entry.file.toPath(), entry.password, entry.keyPassword)
                    "Não foi possível ler: ${validation.error ?: "chave/certificado inválido."}"
                } else {
                    listOf(
                        "Alias: ${info.alias}",
                        "Titular: ${info.subject}",
                        "Emissor: ${info.issuer}",
                        "Válido de: ${Date(info.validFrom)} até ${Date(info.validUntil)}",
                        "SHA-1: ${info.sha1}",
                        "SHA-256: ${info.sha256}",
                    ).joinToString("\n")
                }
            }
            _state.update { it.copy(busy = false, details = text) }
        }
    }
}
