package com.amatchstudio.code.ide

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.amatchstudio.code.i18n.tr
import java.io.File

/** Entrega um APK ao instalador do próprio Android, com o ícone, as permissões, o progresso e o botão Abrir dele. */
internal object ApkInstaller {
    class Problem(val message: String, val packageToRemove: String? = null)

    /** O que o Android recusaria sem dizer porquê. */
    fun problem(context: Context, apk: File): Problem? {
        val manager = context.packageManager
        val archive = manager.getPackageArchiveInfo(apk.absolutePath, signatures()) ?: return Problem("O Android não consegue ler este APK.")
        val minimum = archive.applicationInfo?.minSdkVersion ?: 1
        if (Build.VERSION.SDK_INT < minimum) return Problem("Este APK exige Android API $minimum; este aparelho usa API ${Build.VERSION.SDK_INT}.")
        val installed = installed(context, archive.packageName, signatures()) ?: return null
        val old = signers(installed)
        val new = signers(archive)
        if (old.isNotEmpty() && new.isNotEmpty() && old.intersect(new).isEmpty()) {
            return Problem("Já tens esta app instalada com outra assinatura. Desinstala essa primeiro; os dados dela perdem-se.", archive.packageName)
        }
        if (code(installed) > code(archive)) return Problem("Já tens instalada uma versão mais recente (${installed.versionName}). Sobe a versão do projeto ou desinstala-a.", archive.packageName)
        return null
    }

    fun installed(context: Context, packageName: String, flags: Int = 0): PackageInfo? = runCatching { context.packageManager.getPackageInfo(packageName, flags) }.getOrNull()

    fun open(context: Context, apk: File) {
        val problem = problem(context, apk)
        if (problem != null) {
            Toast.makeText(context, tr(problem.message), Toast.LENGTH_LONG).show()
            // O Android pergunta antes de desinstalar.
            problem.packageToRemove?.let { start(context, Intent(Intent.ACTION_DELETE, Uri.parse("package:$it"))) }
            return
        }
        // O instalador pede ele próprio a permissão para esta origem, se ainda faltar, e continua a seguir.
        start(
            context,
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.files", apk), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    private fun start(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(context, tr("Não foi possível abrir o instalador do Android."), Toast.LENGTH_LONG).show() }
    }

    private fun signatures(): Int = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    private fun signers(info: PackageInfo): Set<String> {
        val found = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } else @Suppress("DEPRECATION") info.signatures
        return found.orEmpty().mapNotNullTo(HashSet()) { it?.toCharsString() }
    }

    fun code(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
}
