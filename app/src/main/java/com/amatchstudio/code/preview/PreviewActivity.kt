@file:Suppress("DEPRECATION")

package com.amatchstudio.code.preview

import android.app.Activity
import android.app.LocalActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.amatchstudio.code.i18n.AppLanguage
import com.amatchstudio.code.i18n.Icon
import com.amatchstudio.code.i18n.RawText
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.IdeButton
import com.amatchstudio.code.ide.IdeIcons
import com.amatchstudio.code.ide.IdeSettings
import com.amatchstudio.code.ide.IdeTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A app do projeto numa moldura de telemóvel, com toques a sério. Corre no processo ":previa". */
class PreviewActivity : ComponentActivity() {
    private class Window(val id: String, val intent: Intent)

    private lateinit var manager: LocalActivityManager
    private lateinit var frame: DeviceFrame
    private val windows = ArrayDeque<Window>()
    private var app: PreviewApp? = null
    private var opened = 0

    private var screen by mutableStateOf(PreviewScreen(PreviewDevice("Este telemóvel", 360, 640)))
    private var title by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var message by mutableStateOf<String?>(null)
    private var closed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        current = this
        reportCrashes()
        manager = LocalActivityManager(this, true).apply { dispatchCreate(null) }
        frame = DeviceFrame(this)
        val own = resources.configuration
        val devices = PreviewDevice.all(own.screenWidthDp, own.screenHeightDp)
        screen = PreviewScreen(devices.first(), dark = own.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        val appearance = IdeSettings(this).appearance.value
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (AppLanguage.isRightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                IdeTheme(appearance.accent, appearance.amoled, appearance.themeId) { Surface(Modifier.fillMaxSize()) { Content(devices) } }
            }
        }
        load()
    }

    private fun load() {
        loading = true
        message = null
        lifecycleScope.launch {
            try {
                val source = File(intent.getStringExtra(APK) ?: throw PreviewException("Não foi possível abrir o APK compilado."))
                val loaded = withContext(Dispatchers.IO) { PreviewApp.load(this@PreviewActivity, source) }
                app = loaded
                title = loaded.label
                applyScreen()
                loaded.start()
                open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(loaded.packageName, loaded.launcher()))
            } catch (failure: Exception) {
                // O Android embrulha o motivo num erro dele.
                message = generateSequence<Throwable>(failure) { it.cause }.firstOrNull { it is PreviewException }?.message ?: throw failure
            }
            loading = false
        }
    }

    private fun applyScreen() {
        val metrics = screen.metrics(resources.displayMetrics)
        frame.setScreen(metrics.widthPixels, metrics.heightPixels)
        app?.configure(screen.configuration(resources.configuration, metrics), metrics)
    }

    /** Rodar ou mudar de tema recria as janelas com o estado guardado, como num telemóvel. */
    private fun change(next: PreviewScreen) {
        screen = next
        if (app == null) return
        val state = manager.saveInstanceState()
        frame.removeAllViews()
        manager.dispatchDestroy(true)
        applyScreen()
        manager = LocalActivityManager(this, true).apply { dispatchCreate(state); dispatchResume() }
        windows.lastOrNull()?.let(::show)
    }

    /**
     * O Android copia o tema desta janela para as que ela contém e só preenche o que faltar com o da app.
     * Com um tema vazio, a app fica com o dela; a interface daqui é Compose e não precisa deste.
     */
    override fun getTheme(): android.content.res.Resources.Theme = if (app == null) super.getTheme() else blankTheme
    private val blankTheme by lazy { resources.newTheme() }

    fun open(intent: Intent) {
        val window = Window("janela${opened++}", intent)
        windows.addLast(window)
        closed = false
        show(window)
    }

    private fun show(window: Window) {
        val slot = Intent(this, PreviewSlot::class.java)
            .putExtra(PreviewSlot.TARGET, window.intent.component!!.className)
            .putExtra(PreviewSlot.INTENT, window.intent)
        val decor = manager.startActivity(window.id, slot)?.decorView ?: return
        (decor.parent as? ViewGroup)?.removeView(decor)
        frame.removeAllViews()
        decor.visibility = View.VISIBLE
        // O Android não pinta o fundo do tema numa janela dentro de outra.
        if (decor.background == null) manager.getActivity(window.id)?.theme?.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))?.let { style ->
            decor.background = style.getDrawable(0)
            style.recycle()
        }
        frame.addView(decor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        decor.requestFocus()
    }

    private fun restart() {
        frame.removeAllViews()
        manager.dispatchDestroy(true)
        manager = LocalActivityManager(this, true).apply { dispatchCreate(null); dispatchResume() }
        windows.clear()
        app?.let { open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(it.packageName, it.launcher())) } ?: load()
    }

    // As janelas da app pedem estas coisas à janela que as contém.

    override fun startActivityFromChild(child: Activity, intent: Intent, requestCode: Int) = startActivityFromChild(child, intent, requestCode, null)

    override fun startActivityFromChild(child: Activity, intent: Intent, requestCode: Int, options: Bundle?) {
        if (app?.owns(intent.component) == true) open(intent) else super.startActivityFromChild(child, intent, -1, options)
    }

    override fun finishFromChild(child: Activity) {
        val id = windows.firstOrNull { manager.getActivity(it.id) === child }?.id ?: return
        // A janela ainda está a meio do seu próprio pedido; fecha-se a seguir.
        frame.post {
            val top = windows.lastOrNull()?.id == id
            windows.removeAll { it.id == id }
            if (top) frame.removeAllViews()
            manager.destroyActivity(id, true)
            val next = windows.lastOrNull()
            if (next == null) closed = true else if (top) show(next)
        }
    }

    override fun onResume() { super.onResume(); manager.dispatchResume() }
    override fun onPause() { super.onPause(); manager.dispatchPause(isFinishing) }
    override fun onStop() { super.onStop(); manager.dispatchStop() }

    override fun onDestroy() {
        manager.dispatchDestroy(isFinishing)
        super.onDestroy()
        if (current === this) current = null
        // As classes e bibliotecas desta versão da app só saem da memória com o processo.
        if (isFinishing) Process.killProcess(Process.myPid())
    }

    /** O erro da app aparece na IDE, que continua aberta por trás. */
    private fun reportCrashes() = Thread.setDefaultUncaughtExceptionHandler { _, error ->
        runCatching { crashFile(this).writeText(crashReport(error)) }
        runCatching { finish() }
        Process.killProcess(Process.myPid())
    }

    @Composable
    private fun Content(devices: List<PreviewDevice>) {
        val colors = MaterialTheme.colorScheme
        BackHandler { manager.currentActivity?.takeIf { windows.isNotEmpty() }?.onBackPressed() ?: finish() }
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { finish() }) { Icon(IdeIcons.close, "Fechar", Modifier.size(20.dp)) }
                Column(Modifier.weight(1f)) {
                    RawText(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    RawText("${screen.widthDp} × ${screen.heightDp} dp", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(IdeIcons.phone, "Escolher o ecrã", Modifier.size(20.dp)) }
                    DropdownMenu(menu, { menu = false }) {
                        devices.forEach { device ->
                            DropdownMenuItem(
                                text = { Text(device.name) },
                                trailingIcon = { if (device == screen.device) Icon(IdeIcons.check, null, Modifier.size(16.dp), tint = colors.primary) },
                                onClick = { menu = false; change(screen.copy(device = device)) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Letra grande") },
                            trailingIcon = { if (screen.largeText) Icon(IdeIcons.check, null, Modifier.size(16.dp), tint = colors.primary) },
                            onClick = { menu = false; change(screen.copy(largeText = !screen.largeText)) },
                        )
                    }
                }
                IconButton(onClick = { change(screen.copy(landscape = !screen.landscape)) }) { Icon(IdeIcons.rotate, "Rodar", Modifier.size(20.dp)) }
                IconButton(onClick = { change(screen.copy(dark = !screen.dark)) }) {
                    Icon(if (screen.dark) IdeIcons.sun else IdeIcons.moon, if (screen.dark) "Tema claro" else "Tema escuro", Modifier.size(20.dp))
                }
                IconButton(onClick = ::restart) { Icon(IdeIcons.refresh, "Recomeçar", Modifier.size(20.dp)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(colors.surfaceContainerLowest).padding(12.dp), contentAlignment = Alignment.Center) {
                if (message == null) AndroidView(factory = { frame }, modifier = Modifier.fillMaxSize())
                val note = message ?: if (closed) "A app fechou-se." else null
                when {
                    loading -> CircularProgressIndicator()
                    note != null -> Column(
                        Modifier.padding(24.dp).background(colors.surfaceContainer, RoundedCornerShape(16.dp)).border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp)).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(note, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                        if (closed) IdeButton(onClick = ::restart) { Text("Abrir outra vez") }
                    }
                }
            }
        }
    }

    companion object {
        private const val APK = "previa.apk"

        @android.annotation.SuppressLint("StaticFieldLeak")
        var current: PreviewActivity? = null
            private set

        fun intent(context: Context, apk: File): Intent = Intent(context, PreviewActivity::class.java).putExtra(APK, apk.path)

        /** A causa primeiro: o Android põe-na no fim, depois de dezenas de linhas dele. */
        internal fun crashReport(error: Throwable): String {
            val cause = generateSequence(error) { it.cause }.take(20).last()
            return (cause.stackTraceToString() + if (cause === error) "" else "\n" + error.stackTraceToString()).take(20_000)
        }

        fun crashFile(context: Context) = File(context.filesDir, "previa-erro.txt")
    }
}

/** Mede a app no tamanho exato do ecrã escolhido e encolhe o resultado até caber; os toques acompanham a escala. */
private class DeviceFrame(context: Context) : FrameLayout(context) {
    private var screenWidth = 1
    private var screenHeight = 1

    init {
        clipToPadding = true
        clipChildren = true
        // Uma app clara pediria ícones escuros na barra do telemóvel, que aqui pertence à IDE.
        val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        viewTreeObserver.addOnPreDrawListener {
            for (i in 0 until childCount) getChildAt(i).let { if (it.systemUiVisibility and light != 0) it.systemUiVisibility = it.systemUiVisibility and light.inv() }
            true
        }
    }

    fun setScreen(width: Int, height: Int) {
        screenWidth = width.coerceAtLeast(1)
        screenHeight = height.coerceAtLeast(1)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        val width = MeasureSpec.makeMeasureSpec(screenWidth, MeasureSpec.EXACTLY)
        val height = MeasureSpec.makeMeasureSpec(screenHeight, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val scale = minOf(measuredWidth / screenWidth.toFloat(), measuredHeight / screenHeight.toFloat(), 1f)
        for (i in 0 until childCount) getChildAt(i).apply {
            pivotX = 0f
            pivotY = 0f
            scaleX = scale
            scaleY = scale
            translationX = (this@DeviceFrame.measuredWidth - screenWidth * scale) / 2
            translationY = (this@DeviceFrame.measuredHeight - screenHeight * scale) / 2
            layout(0, 0, screenWidth, screenHeight)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, 18 * resources.displayMetrics.density / scale)
            }
        }
    }

    private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
        color = 0x66A0AEC4
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        val screen = getChildAt(0) ?: return
        val radius = 18 * resources.displayMetrics.density
        canvas.drawRoundRect(screen.translationX, screen.translationY, screen.translationX + screenWidth * screen.scaleX, screen.translationY + screenHeight * screen.scaleY, radius, radius, edge)
    }

    /** As barras do telemóvel já ficaram fora da moldura. */
    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets = super.dispatchApplyWindowInsets(insets.consumeSystemWindowInsets())
}
