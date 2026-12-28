package com.amatchstudio.code.ide

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amatchstudio.code.R
import com.amatchstudio.code.i18n.RawText

/** Como o logótipo se apresenta para se ver bem no tema claro e no escuro. */
internal enum class LogoStyle {
    /** Símbolo a cores sobre o fundo da app. */
    COLOR,

    /** Símbolo de uma só cor: toma a cor do texto. */
    TINTED,

    /** Já traz o seu próprio fundo e ocupa o quadrado inteiro. */
    TILE,

    /** Tem partes pretas: precisa de um fundo branco. */
    PLATE,
}

internal class AgentLogo(@param:DrawableRes val image: Int, val style: LogoStyle)

/** Logótipos oficiais dos agentes, usados só para os identificar. As marcas são dos respetivos donos. */
internal object AgentLogos {
    private val byId = mapOf(
        "aider" to AgentLogo(R.drawable.agent_aider, LogoStyle.TILE),
        "amp" to AgentLogo(R.drawable.agent_amp, LogoStyle.COLOR),
        "antigravity" to AgentLogo(R.drawable.agent_antigravity, LogoStyle.COLOR),
        "claude-code" to AgentLogo(R.drawable.agent_claude_code, LogoStyle.COLOR),
        "cline" to AgentLogo(R.drawable.agent_cline, LogoStyle.TINTED),
        "codebuddy" to AgentLogo(R.drawable.agent_codebuddy, LogoStyle.TILE),
        "codex" to AgentLogo(R.drawable.agent_codex, LogoStyle.TILE),
        "command-code" to AgentLogo(R.drawable.agent_command_code, LogoStyle.TINTED),
        "continue" to AgentLogo(R.drawable.agent_continue, LogoStyle.TILE),
        "crush" to AgentLogo(R.drawable.agent_crush, LogoStyle.COLOR),
        "cursor" to AgentLogo(R.drawable.agent_cursor, LogoStyle.TINTED),
        "droid" to AgentLogo(R.drawable.agent_droid, LogoStyle.TILE),
        "every-code" to AgentLogo(R.drawable.agent_every_code, LogoStyle.COLOR),
        "gemini-cli" to AgentLogo(R.drawable.agent_gemini_cli, LogoStyle.TILE),
        "github-copilot" to AgentLogo(R.drawable.agent_github_copilot, LogoStyle.TINTED),
        "goose" to AgentLogo(R.drawable.agent_goose, LogoStyle.TINTED),
        "gptme" to AgentLogo(R.drawable.agent_gptme, LogoStyle.COLOR),
        "grok" to AgentLogo(R.drawable.agent_grok, LogoStyle.TINTED),
        "hermes" to AgentLogo(R.drawable.agent_hermes, LogoStyle.TINTED),
        "junie" to AgentLogo(R.drawable.agent_junie, LogoStyle.COLOR),
        "kilo" to AgentLogo(R.drawable.agent_kilo, LogoStyle.TINTED),
        "kimi-code" to AgentLogo(R.drawable.agent_kimi_code, LogoStyle.PLATE),
        "kiro" to AgentLogo(R.drawable.agent_kiro, LogoStyle.TILE),
        "letta-code" to AgentLogo(R.drawable.agent_letta_code, LogoStyle.TINTED),
        "mimo-code" to AgentLogo(R.drawable.agent_mimo_code, LogoStyle.TINTED),
        "minimax-code" to AgentLogo(R.drawable.agent_minimax_code, LogoStyle.COLOR),
        "mistral-vibe" to AgentLogo(R.drawable.agent_mistral_vibe, LogoStyle.COLOR),
        "muse-code" to AgentLogo(R.drawable.agent_muse_code, LogoStyle.COLOR),
        "nanocoder" to AgentLogo(R.drawable.agent_nanocoder, LogoStyle.TINTED),
        "opencode" to AgentLogo(R.drawable.agent_opencode, LogoStyle.TINTED),
        "openhands" to AgentLogo(R.drawable.agent_openhands, LogoStyle.COLOR),
        "pi" to AgentLogo(R.drawable.agent_pi, LogoStyle.TINTED),
        "qoder" to AgentLogo(R.drawable.agent_qoder, LogoStyle.PLATE),
        "qwen-code" to AgentLogo(R.drawable.agent_qwen_code, LogoStyle.COLOR),
    )

    fun of(agentId: String?): AgentLogo? = byId[agentId]
}

/** O logótipo do agente ou, se não houver, a inicial do nome numa cor estável. */
@Composable
internal fun AgentBadge(agentId: String?, name: String, command: String, size: Dp = 38.dp) {
    val logo = AgentLogos.of(agentId)
    val shape = RoundedCornerShape(if (size < 30.dp) 6.dp else IdeUiMetrics.Radius.control)
    val fallback = Color.hsv(Math.floorMod(command.hashCode(), 360).toFloat(), 0.45f, 0.95f)
    val ground = when (logo?.style) {
        null -> fallback.copy(alpha = 0.18f)
        LogoStyle.PLATE -> Color.White
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Box(Modifier.size(size).clip(shape).background(ground), contentAlignment = Alignment.Center) {
        if (logo == null) {
            RawText(name.take(1).uppercase(), color = fallback, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        } else {
            Image(
                painterResource(logo.image),
                contentDescription = null, // o nome está sempre escrito ao lado
                modifier = Modifier.size(if (logo.style == LogoStyle.TILE) size else size * 0.68f),
                colorFilter = if (logo.style == LogoStyle.TINTED) ColorFilter.tint(MaterialTheme.colorScheme.onSurface) else null,
            )
        }
    }
}
