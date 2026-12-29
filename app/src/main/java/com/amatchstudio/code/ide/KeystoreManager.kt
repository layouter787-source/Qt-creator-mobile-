package com.amatchstudio.code.ide

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amatchstudio.code.ai.KeyCipher
import com.amatchstudio.code.buildengine.KeystoreCrypto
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

    /** O que a Google Play não aceita numa chave, ou null se serve. */
    fun publishingProblem(validUntil: Long, algorithm: String, bits: Int): String? = when {
        validUntil < System.currentTimeMillis() -> "O certificado já expirou."
        validUntil < KeystoreCrypto.PLAY_MINIMUM_EXPIRY -> "A Google Play não aceita esta chave: a validade tem de passar de 22 de outubro de 2033."
        algorithm == "RSA" && bits < 2048 -> "A Google Play só aceita chaves RSA com 2048 bits ou mais."
        else -> null
    }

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
    private val dir = File(context.filesDir, "keystores").apply {
        mkdirs()
        // Restos de uma criação ou importação que o sistema interrompeu.
        val old = System.currentTimeMillis() - 3_600_000
        listFiles()?.filter { it.extension != "keystore" && it.lastModified() < old }?.forEach { it.delete() }
    }

    /** A impressão do certificado. Abrir a chave é lento de propósito, por isso fica guardada; é pública e nunca muda. */
    fun certificate(entry: KeystoreEntry): String? = prefs.getString("cert:${entry.id}", null)
        ?: KeystoreCrypto.inspect(entry.file.toPath(), entry.password, entry.alias, entry.keyPassword)?.sha256?.also { prefs.edit().putString("cert:${entry.id}", it).apply() }

    fun fileFor(id: String) = File(dir, "$id.keystore")

    /** O registo tal como está guardado. Um registo ilegível falha aqui em vez de ser tratado como vazio e reescrito. */
    private fun records(): JSONArray = JSONArray(prefs.getString("items", "[]"))

    fun list(): List<KeystoreEntry> {
        val array = runCatching { records() }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                val file = fileFor(o.getString("id"))
                val storePassword = KeyCipher.decrypt(o.optString("pw", ""))
                val keyPassword = KeyCipher.decrypt(o.optString("kp", o.optString("pw", "")))
                KeystoreEntry(o.getString("id"), o.getString("name"), file, o.getString("alias"), storePassword, keyPassword).takeIf { file.isFile }
            }.getOrNull()
        }
    }

    private fun write(array: JSONArray) {
        check(prefs.edit().putString("items", array.toString()).commit()) { "Não foi possível guardar o registo das chaves." }
    }

    var selectedId: String?
        get() = prefs.getString("selected", null)
        set(value) { prefs.edit().putString("selected", value).apply() }

    fun add(entry: KeystoreEntry) {
        val known = list().map { it.id }
        write(
            records().put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("alias", entry.alias)
                    .put("pw", KeyCipher.encrypt(entry.password))
                    .put("kp", KeyCipher.encrypt(entry.keyPassword)),
            ),
        )
        if (selectedId !in known) selectedId = entry.id
    }

    fun remove(id: String) {
        val old = records()
        val kept = JSONArray()
        for (i in 0 until old.length()) old.getJSONObject(i).let { if (it.optString("id") != id) kept.put(it) }
        write(kept)
        fileFor(id).delete()
        if (selectedId == id) selectedId = list().firstOrNull()?.id
    }

    /** Uma app só se atualiza com a chave da primeira versão, por isso cada projeto lembra-se da sua. */
    fun useFor(project: File, id: String) {
        val app = AppSigning.packageOf(project)
        prefs.edit().putString("project:${project.absolutePath}", id).apply { if (app != null) putString("app:$app", id) }.apply()
    }

    /** O número da última versão assinada desta app, ou 0. */
    fun releasedCode(packageName: String): Long = prefs.getLong("code:$packageName", 0)

    fun released(packageName: String, code: Long) {
        if (code > releasedCode(packageName)) prefs.edit().putLong("code:$packageName", code).apply()
    }

    /** A chave deste projeto (ver [AppSigning.choose]), ou null se a que ele usou já não está aqui. Lê chaves: fora do fio da interface. */
    fun entryFor(project: File): KeystoreEntry? {
        val items = list()
        val app = AppSigning.packageOf(project)
        val own = prefs.getString("project:${project.absolutePath}", null)
        val used = own ?: app?.let { prefs.getString("app:$it", null) }
        val installed = if (app == null || items.any { it.id == used }) null else (AppSigning.installed(context, app, items) as? AppSigning.Installed.Known)?.key?.id
        val id = AppSigning.choose(own, installed, app?.let { prefs.getString("app:$it", null) }, selectedId, items.map { it.id })
        return items.firstOrNull { it.id == id }
    }

    fun specFor(project: File): SigningSpec? {
        val entry = entryFor(project) ?: run {
            check(list().isEmpty()) { "A chave que assinou esta app já não está aqui. Importa a cópia dela em Definições > Chaves de assinatura, ou escolhe outra em APK assinado; com outra chave a app instalada não se atualiza." }
            return null
        }
        check(entry.password.isNotEmpty()) { "A senha guardada da chave '${entry.name}' já não se consegue ler neste aparelho. Escreve-a outra vez em Definições > Chaves de assinatura." }
        useFor(project, entry.id)
        return SigningSpec(entry.file, entry.password, entry.alias, entry.keyPassword)
    }

    /**
     * A chave para o botão Executar. Se a app instalada já tem a chave do projeto, a compilação de teste usa a mesma,
     * senão o Android recusava-a. Em todos os outros casos devolve null e fica a chave de teste.
     */
    fun testSpecFor(project: File): SigningSpec? = runCatching {
        val app = AppSigning.packageOf(project) ?: return null
        val installed = AppSigning.installed(context, app, list()) as? AppSigning.Installed.Known ?: return null
        installed.key.let { SigningSpec(it.file, it.password, it.alias, it.keyPassword) }
    }.getOrNull()

    /** Volta a guardar a senha de uma chave cujo registo o aparelho deixou de conseguir ler. */
    fun restorePassword(id: String, password: String) {
        val all = records()
        for (i in 0 until all.length()) all.getJSONObject(i).let { if (it.optString("id") == id) it.put("pw", KeyCipher.encrypt(password)).put("kp", KeyCipher.encrypt(password)) }
        write(all)
    }
}

data class KeystoreUiState(
    val items: List<KeystoreEntry> = emptyList(),
    val selectedId: String? = null,
    val busy: Boolean = false,
    val details: KeystoreDetails? = null,
)

/** [text] é o que se mostra; [warning] diz o que impede publicar com esta chave. */
data class KeystoreDetails(val text: String, val warning: String? = null)

class KeystoreViewModel(application: Application) : AndroidViewModel(application) {
    private val store = KeystoreStore(application)
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<KeystoreUiState> = _state.asStateFlow()

    private fun snapshot(busy: Boolean = false, details: KeystoreDetails? = null): KeystoreUiState {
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

    fun restorePassword(entry: KeystoreEntry, password: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    // As chaves guardadas aqui são sempre PKCS12 com uma só senha.
                    val check = KeystoreCrypto.validate(entry.file.toPath(), password, password)
                    if (check.valid) { store.restorePassword(entry.id, password); null } else "A senha não abre esta chave."
                }.getOrElse { it.message ?: it.javaClass.simpleName }
            }
            _state.value = snapshot()
            onResult(error)
        }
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
        keySize: Int,
        confirmation: String,
        onResult: (String?) -> Unit,
    ) {
        val problem = when {
            name.isBlank() -> "Informe um nome para o keystore."
            commonName.isBlank() -> "Informe o nome do titular (CN)."
            country.isNotBlank() && !country.matches(Regex("[A-Za-z]{2}")) -> "O país deve usar o código de duas letras (por exemplo, AO)."
            years !in 1..100 -> "A validade deve estar entre 1 e 100 anos."
            password != confirmation -> "As duas senhas não são iguais."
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
                        keySize,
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
            val details = withContext(Dispatchers.IO) {
                val info = KeystoreCrypto.inspect(
                    entry.file.toPath(), entry.password, entry.alias, entry.keyPassword,
                )
                if (info == null) {
                    val validation = KeystoreCrypto.validate(entry.file.toPath(), entry.password, entry.keyPassword)
                    KeystoreDetails("Não foi possível ler: ${validation.error ?: "chave/certificado inválido."}")
                } else {
                    val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG)
                    KeystoreDetails(
                        listOf(
                            "Alias: ${info.alias}",
                            "Titular: ${info.subject}",
                            "Emissor: ${info.issuer}",
                            "Chave: ${info.algorithm} ${info.keyBits} bits",
                            "Válido de: ${date.format(Date(info.validFrom))}",
                            "Válido até: ${date.format(Date(info.validUntil))}",
                            "SHA-1: ${info.sha1}",
                            "SHA-256: ${info.sha256}",
                        ).joinToString("\n"),
                        KeystoreRules.publishingProblem(info.validUntil, info.algorithm, info.keyBits),
                    )
                }
            }
            _state.update { it.copy(busy = false, details = details) }
        }
    }

    /** Escreve uma cópia no sítio que a pessoa escolheu: a chave inteira ou só o certificado público. */
    fun export(entry: KeystoreEntry, uri: Uri, certificateOnly: Boolean, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                try {
                    val bytes = if (certificateOnly) {
                        KeystoreCrypto.certificatePem(entry.file.toPath(), entry.password, entry.alias, entry.keyPassword)?.toByteArray()
                            ?: error("não foi possível ler o certificado")
                    } else entry.file.readBytes()
                    val resolver = getApplication<Application>().contentResolver
                    (resolver.openOutputStream(uri, "wt") ?: error("o destino não abriu")).use { it.write(bytes) }
                    val written = resolver.openInputStream(uri)?.use { it.readBytes() }
                    check(written.contentEquals(bytes)) { "a cópia não ficou igual ao original" }
                    if (certificateOnly) "Certificado guardado." else "Cópia da chave guardada e confirmada."
                } catch (e: Exception) {
                    "Falha ao exportar: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            onResult(message)
        }
    }
}
