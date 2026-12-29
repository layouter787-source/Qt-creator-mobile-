package com.amatchstudio.code.preview

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import dalvik.system.DexClassLoader
import java.io.File
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser

/** Uma falha que se explica a quem está a criar a app, sem relatório técnico. */
class PreviewException(message: String) : Exception(message)

/**
 * A app do projeto a correr dentro da IDE, sem ser instalada: o código vem do APK acabado de compilar, com
 * os recursos dele. Só vive no processo ":previa"; se falhar ou ficar presa, a IDE continua aberta.
 */
class PreviewApp private constructor(private val host: Context, private val info: PackageInfo, private val apk: File, private val loader: ClassLoader, private val assets: AssetManager) {
    val packageName: String = info.packageName
    private val appInfo: ApplicationInfo = info.applicationInfo!!
    private var configuration = Configuration(host.resources.configuration)
    private var metrics = DisplayMetrics().apply { setTo(host.resources.displayMetrics) }
    private var application: Application? = null
    private val storage = File(host.filesDir, "previa/$packageName").apply { mkdirs() }

    val label: String get() = appInfo.nonLocalizedLabel?.toString() ?: runCatching { resources(configuration).getText(appInfo.labelRes).toString() }.getOrDefault(packageName)

    fun owns(component: ComponentName?): Boolean = component != null && info.activities.orEmpty().any { it.name == component.className }

    @Suppress("DEPRECATION")
    fun resources(config: Configuration): Resources = Resources(assets, metrics, config)

    /** O ecrã simulado. Vale para as janelas abertas a partir daqui. */
    fun configure(config: Configuration, size: DisplayMetrics) {
        configuration = config
        metrics = size
        application?.let { app -> swapResources(app); app.onConfigurationChanged(config) }
    }

    fun start() {
        if (application != null) return
        val context = PreviewContext(host.applicationContext, configuration)
        val app = loader.loadClass(appInfo.className ?: Application::class.java.name).getDeclaredConstructor().newInstance() as Application
        application = app
        Application::class.java.getDeclaredMethod("attach", Context::class.java).apply { isAccessible = true }.invoke(app, context)
        app.onCreate()
    }

    /** O ecrã que o telemóvel abriria ao tocar no ícone, lido do manifesto que está no APK. */
    fun launcher(): String {
        for (cookie in 1..32) {
            val parser = runCatching { assets.openXmlResourceParser(cookie, "AndroidManifest.xml") }.getOrNull() ?: continue
            parser.use {
                var activity: String? = null
                var main = false
                while (it.next() != XmlPullParser.END_DOCUMENT) {
                    if (it.eventType == XmlPullParser.END_TAG && it.name in ACTIVITIES) activity = null
                    if (it.eventType == XmlPullParser.END_TAG && it.name == "intent-filter") main = false
                    if (it.eventType != XmlPullParser.START_TAG) continue
                    when (it.name) {
                        "manifest" -> if (it.getAttributeValue(null, "package") != packageName) break
                        "activity" -> activity = it.getAttributeValue(ANDROID, "name")
                        "activity-alias" -> activity = it.getAttributeValue(ANDROID, "targetActivity")
                        "action" -> if (it.getAttributeValue(ANDROID, "name") == Intent.ACTION_MAIN) main = true
                        "category" -> if (main && it.getAttributeValue(ANDROID, "name") == Intent.CATEGORY_LAUNCHER) activity?.let { name -> return qualified(name) }
                    }
                }
            }
        }
        return info.activities?.firstOrNull()?.name ?: throw PreviewException("Esta app não tem nenhum ecrã para mostrar.")
    }

    private fun qualified(name: String) = when { name.startsWith(".") -> packageName + name; '.' !in name -> "$packageName.$name"; else -> name }

    fun create(className: String): Activity {
        if (className == "android.app.NativeActivity") throw PreviewException("Esta app é feita só em C++ e desenha no ecrã inteiro. Usa Executar para a instalar e ver.")
        return loader.loadClass(className).getDeclaredConstructor().newInstance() as Activity
    }

    fun isFrom(activity: Activity) = activity.javaClass.classLoader === loader

    /** A janela nasceu com o contexto da IDE; antes do onCreate passa a ter o contexto e o tema da app. */
    fun adopt(activity: Activity) {
        set(ContextWrapper::class.java, activity, "mBase", PreviewContext(activity.baseContext, configuration))
        listOf("mResources", "mTheme", "mInflater").forEach { set(ContextThemeWrapper::class.java, activity, it, null) }
        set(ContextThemeWrapper::class.java, activity, "mThemeResource", 0)
        set(Activity::class.java, activity, "mApplication", application)
        val declared = info.activities.orEmpty().firstOrNull { it.name == activity.javaClass.name }
        activity.setTheme(declared?.themeResource?.takeIf { it != 0 } ?: android.R.style.Theme_DeviceDefault_Light_DarkActionBar)
        @Suppress("DEPRECATION")
        activity.intent = activity.intent.getParcelableExtra<Intent>(PreviewSlot.INTENT) ?: Intent(Intent.ACTION_MAIN)
        activity.title = label
    }

    private fun swapResources(app: Application) {
        (app.baseContext as? PreviewContext)?.configure(configuration)
    }

    private inner class PreviewContext(base: Context, private var config: Configuration) : ContextWrapper(base) {
        private var own: Resources = resources(config)
        private var ownTheme: Resources.Theme? = null
        private var inflater: LayoutInflater? = null

        fun configure(next: Configuration) { config = next; own = resources(next); ownTheme = null }

        override fun getResources(): Resources = own
        override fun getAssets(): AssetManager = own.assets
        override fun getClassLoader() = loader
        override fun getPackageName() = this@PreviewApp.packageName
        override fun getPackageCodePath(): String = apk.path
        override fun getPackageResourcePath(): String = apk.path
        override fun getApplicationInfo() = appInfo
        override fun getApplicationContext(): Context = application ?: this
        override fun getTheme(): Resources.Theme = ownTheme ?: own.newTheme().also { theme ->
            theme.applyStyle(appInfo.theme.takeIf { it != 0 } ?: android.R.style.Theme_DeviceDefault_Light_DarkActionBar, true)
            ownTheme = theme
        }
        override fun setTheme(resid: Int) { theme.applyStyle(resid, true) }
        override fun createConfigurationContext(override: Configuration): Context = PreviewContext(baseContext, Configuration(config).apply { updateFrom(override) })
        override fun getSystemService(name: String): Any? =
            if (name == LAYOUT_INFLATER_SERVICE) inflater ?: LayoutInflater.from(baseContext).cloneInContext(this).also { inflater = it }
            else super.getSystemService(name)

        override fun startActivity(intent: Intent) = startActivity(intent, null)
        override fun startActivity(intent: Intent, options: Bundle?) {
            val screen = PreviewActivity.current
            if (owns(intent.component) && screen != null) screen.open(intent) else super.startActivity(intent, options)
        }

        // Os dados da app ficam numa pasta só dela, longe dos da IDE.
        private fun folder(name: String) = File(storage, name).apply { mkdirs() }
        override fun getDataDir(): File = storage
        override fun getFilesDir() = folder("files")
        override fun getNoBackupFilesDir() = folder("no_backup")
        override fun getCacheDir() = folder("cache")
        override fun getCodeCacheDir() = folder("code_cache")
        override fun getDir(name: String, mode: Int) = folder("app_$name")
        override fun getFileStreamPath(name: String) = File(filesDir, name)
        override fun openFileInput(name: String) = getFileStreamPath(name).inputStream()
        override fun openFileOutput(name: String, mode: Int) = java.io.FileOutputStream(getFileStreamPath(name), mode and MODE_APPEND != 0)
        override fun deleteFile(name: String) = getFileStreamPath(name).delete()
        override fun fileList(): Array<String> = filesDir.list() ?: emptyArray()
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("previa_${packageName}_$name", mode)
        override fun deleteSharedPreferences(name: String) = super.deleteSharedPreferences("previa_${packageName}_$name")
        override fun getDatabasePath(name: String) = if (name.startsWith("/")) File(name) else File(folder("databases"), name)
        override fun databaseList(): Array<String> = folder("databases").list() ?: emptyArray()
        override fun deleteDatabase(name: String) = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errors: DatabaseErrorHandler?): SQLiteDatabase =
            SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errors)
    }

    companion object {
        private const val ANDROID = "http://schemas.android.com/apk/res/android"
        private val ACTIVITIES = setOf("activity", "activity-alias")

        /** Há uma app de cada vez neste processo. */
        @SuppressLint("StaticFieldLeak")
        @Volatile var current: PreviewApp? = null
            private set

        fun load(host: Context, source: File): PreviewApp {
            // Uma compilação nova escreve por cima do APK; a prévia usa a sua cópia.
            val work = File(host.cacheDir, "previa").apply { deleteRecursively(); mkdirs() }
            val apk = source.copyTo(File(work, "app-${System.nanoTime()}.apk"))
            val packages = host.packageManager
            @Suppress("DEPRECATION")
            val info = packages.getPackageArchiveInfo(apk.path, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
                ?: throw PreviewException("Não foi possível abrir o APK compilado.")
            val application = info.applicationInfo ?: throw PreviewException("Não foi possível abrir o APK compilado.")
            if (application.minSdkVersion > Build.VERSION.SDK_INT) throw PreviewException("Esta app pede um Android mais recente do que o deste telemóvel.")
            val libraries = File(work, "lib").apply { mkdirs() }
            extractLibraries(apk, libraries)
            application.sourceDir = apk.path
            application.publicSourceDir = apk.path
            application.nativeLibraryDir = libraries.path
            val loader = DexClassLoader(apk.path, null, libraries.path, Activity::class.java.classLoader)
            val assets = packages.getResourcesForApplication(application).assets
            hook()
            return PreviewApp(host, info, apk, loader, assets).also { current = it }
        }

        private fun extractLibraries(apk: File, target: File) = ZipFile(apk).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") && it.endsWith(".so") }.toList()
            if (names.isEmpty()) return@use
            val runs = if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
            val abi = runs.firstOrNull { abi -> names.any { it.startsWith("lib/$abi/") } }
                ?: throw PreviewException("O APK não traz bibliotecas C++ para este telemóvel.")
            names.filter { it.startsWith("lib/$abi/") }.forEach { name ->
                zip.getInputStream(zip.getEntry(name)).use { input -> File(target, name.substringAfterLast('/')).outputStream().use(input::copyTo) }
            }
        }

        /** Só neste processo: quando o Android vai criar o [PreviewSlot], cria-se em vez dele a janela da app. */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun hook() {
            val type = Class.forName("android.app.ActivityThread")
            val thread = type.getDeclaredMethod("currentActivityThread").apply { isAccessible = true }.invoke(null)
            val field = type.getDeclaredField("mInstrumentation").apply { isAccessible = true }
            if (field.get(thread) !is PreviewInstrumentation) field.set(thread, PreviewInstrumentation())
        }

        private fun set(type: Class<*>, target: Any, name: String, value: Any?) =
            type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private class PreviewInstrumentation : Instrumentation() {
        override fun newActivity(cl: ClassLoader, className: String, intent: Intent?): Activity {
            val target = intent?.takeIf { className == PreviewSlot::class.java.name }?.getStringExtra(PreviewSlot.TARGET)
            return if (target == null) super.newActivity(cl, className, intent) else checkNotNull(current).create(target)
        }

        override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
            current?.takeIf { it.isFrom(activity) }?.adopt(activity)
            super.callActivityOnCreate(activity, icicle)
        }
    }
}

/** O lugar declarado no manifesto que a janela da app ocupa. Nunca chega a existir como tal. */
class PreviewSlot : Activity() {
    companion object {
        const val TARGET = "previa.classe"
        const val INTENT = "previa.pedido"
    }
}
