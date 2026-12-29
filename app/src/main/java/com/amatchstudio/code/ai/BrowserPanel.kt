package com.amatchstudio.code.ai

import android.app.Application
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeUiMetrics

/** A página que o agente está a usar, para a pessoa ver, entrar numa conta ou resolver o que só ela pode. */
@Composable
fun BrowserPanel() {
    val state by AgentBrowser.state.collectAsStateWithLifecycle()
    if (!state.shown) return
    val app = LocalContext.current.applicationContext as Application
    val colors = MaterialTheme.colorScheme
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.clearFocus(); keyboard?.hide() }
    BackHandler { if (!AgentBrowser.goBack(app)) AgentBrowser.show(false) }
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { AgentBrowser.show(false) }) { Icon(IdeIcons.arrowBack, "Voltar", Modifier.size(IdeUiMetrics.Icon.standard), tint = colors.onSurface) }
            Column(Modifier.weight(1f)) {
                RawText(state.title.ifBlank { state.url }, style = MaterialTheme.typography.titleSmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RawText(state.url, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { AgentBrowser.viewFor(app).reload() }) { Icon(IdeIcons.refresh, "Atualizar", Modifier.size(IdeUiMetrics.Icon.standard), tint = colors.onSurfaceVariant) }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    val page = AgentBrowser.viewFor(app)
                    (page.parent as? ViewGroup)?.removeView(page)
                    addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            // A página continua viva para o agente depois de o painel fechar.
            onRelease = { frame -> (frame.getChildAt(0) as? android.webkit.WebView)?.let { frame.removeView(it); AgentBrowser.fit(it) } },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
