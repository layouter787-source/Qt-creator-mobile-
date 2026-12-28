package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.tr
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast

/**
 * Receives the authoritative result from Android's PackageInstaller.
 * This exposes the real failure reason instead of the generic "App not installed" dialog.
 */
class ApkInstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
                }
                if (confirmation == null) {
                    Toast.makeText(context, tr("O Android não forneceu a confirmação da instalação."), Toast.LENGTH_LONG).show()
                } else {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmation) }
                        .onFailure {
                            Toast.makeText(context, tr("Não foi possível abrir a confirmação: ${it.message}"), Toast.LENGTH_LONG).show()
                        }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, tr("Aplicação instalada com sucesso."), Toast.LENGTH_LONG).show()
            }

            else -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val reason = when (status) {
                    PackageInstaller.STATUS_FAILURE_INVALID -> "APK inválido ou manifesto/DEX rejeitado"
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> "Conflito com a aplicação instalada; verifica pacote e assinatura"
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Incompatibilidade com Android ou arquitetura ABI"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Espaço de armazenamento insuficiente"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Instalação bloqueada pelo sistema ou administrador"
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalação cancelada"
                    else -> "Falha do PackageInstaller"
                }
                val message = buildString {
                    append(reason)
                    append(" (código ")
                    append(status)
                    append(')')
                    if (detail.isNotBlank()) {
                        append(": ")
                        append(detail)
                    }
                }
                Toast.makeText(context, tr(message), Toast.LENGTH_LONG).show()
            }
        }
    }
}
