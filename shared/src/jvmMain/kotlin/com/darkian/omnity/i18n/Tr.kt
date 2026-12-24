package com.darkian.omnity.i18n

import android.content.Context
import android.util.Log
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The app's words in the chosen language, on the phone and on the desktop alike.
 *
 * Every text is looked up by its English wording, so the English in the code is both the
 * key and what shows when a language has no translation for it. Translations live in
 * `assets/i18n/<tag>.json`, one object per language mapping English to the translation
 * (on the desktop the same files arrive as classpath resources).
 * A text with values in it is written with numbered places, `"{0} songs"`, and filled
 * by [f], so a language can put the number wherever its grammar wants it.
 *
 * Screens translate as they draw (the app's own `Text` and `Icon` call [t]), so changing
 * the language takes effect on the next frame drawn; nothing holds on to an old wording.
 * [languageFlow] carries the change to the screens that draw outside a composition (the
 * desktop's root, for its layout direction) and to this module's own `Text`, which
 * subscribes to it. The phone drives [use] from its language setting; the desktop drives
 * [init] and [select], which keep the listener's choice in its own preferences.
 */
object Tr {
    data class Choice(val tag: String, val label: String)

    /** English plus all 35 translated languages shipped in `core/src/main/assets/i18n/`. */
    val CHOICES: List<Choice> = listOf(
        Choice("en", "English"),
        Choice("ar", "العربية"),
        Choice("bn", "বাংলা"),
        Choice("cs", "Čeština"),
        Choice("de", "Deutsch"),
        Choice("el", "Ελληνικά"),
        Choice("es", "Español"),
        Choice("fa", "فارسی"),
        Choice("fr", "Français"),
        Choice("gu", "ગુજરાતી"),
        Choice("hi", "हिन्दी"),
        Choice("hu", "Magyar"),
        Choice("id", "Bahasa Indonesia"),
        Choice("it", "Italiano"),
        Choice("ja", "日本語"),
        Choice("kn", "ಕನ್ನಡ"),
        Choice("ko", "한국어"),
        Choice("ml", "മലയാളം"),
        Choice("mr", "मराठी"),
        Choice("ms", "Bahasa Melayu"),
        Choice("nl", "Nederlands"),
        Choice("pa", "ਪੰਜਾਬੀ"),
        Choice("pl", "Polski"),
        Choice("pt", "Português"),
        Choice("ro", "Română"),
        Choice("ru", "Русский"),
        Choice("sv", "Svenska"),
        Choice("ta", "தமிழ்"),
        Choice("te", "తెలుగు"),
        Choice("th", "ไทย"),
        Choice("tr", "Türkçe"),
        Choice("uk", "Українська"),
        Choice("ur", "اردو"),
        Choice("vi", "Tiếng Việt"),
        Choice("zh-CN", "简体中文"),
        Choice("zh-TW", "繁體中文"),
    )

    /** The languages there are translations for, by the tag their file is named after. */
    val TAGS: List<String> = CHOICES.map { it.tag }.filter { it != "en" }

    private val RTL_LANGS = setOf("ar", "fa", "ur")
    private const val PREFS_NAME = "omnity_desktop_i18n"
    private const val KEY_LANG = "language"

    @Volatile private var table: Map<String, String> = emptyMap()
    @Volatile var language: String = "en"
        private set

    private val _languageFlow = MutableStateFlow("en")

    /** The current [language] as a flow, for screens that must redraw when it changes. */
    val languageFlow: StateFlow<String> = _languageFlow.asStateFlow()

    private var appCtx: Context? = null

    val isRtl: Boolean get() = language in RTL_LANGS

    /**
     * Uses [tag] from now on ("" for the phone's own language). Reads its file once;
     * a language without one, or English, shows the English wording.
     */
    fun use(context: Context, tag: String) {
        appCtx = context.applicationContext
        val resolved = resolve(tag.ifBlank { systemTag() })
        if (resolved == language && (resolved == "en" || table.isNotEmpty())) return
        applyResolved(resolved, if (resolved == "en") emptyMap() else load(context, resolved))
    }

    /** Starts the desktop's translations from the listener's saved choice (English if none). */
    fun init(context: Context) {
        appCtx = context.applicationContext
        val saved = context.getSharedPreferences(PREFS_NAME, 0).getString(KEY_LANG, "en")?.trim().orEmpty()
        applyTag(saved.ifBlank { "en" }, persist = false)
    }

    /** The desktop's language picker: uses [tag] and saves it for the next start. */
    fun select(tag: String) {
        applyTag(tag.trim().ifBlank { "en" }, persist = true)
    }

    private fun applyTag(tag: String, persist: Boolean) {
        val resolved = resolve(tag)
        if (persist) {
            appCtx?.getSharedPreferences(PREFS_NAME, 0)?.edit()?.putString(KEY_LANG, resolved)?.apply()
        }
        val context = appCtx
        val loaded = when {
            resolved == "en" -> emptyMap()
            context != null -> load(context, resolved)
            else -> loadClasspath(resolved)
        }
        applyResolved(resolved, loaded)
    }

    private fun applyResolved(resolved: String, entries: Map<String, String>) {
        table = entries
        language = resolved
        _languageFlow.value = resolved
    }

    /** [english] in the current language. */
    fun t(english: String): String = if (table.isEmpty()) english else table[english] ?: english

    /** [template] in the current language, with `{0}`, `{1}`… replaced by [args] in order. */
    fun f(template: String, vararg args: Any?): String = fill(t(template), args)

    fun fill(text: String, args: Array<out Any?>): String {
        if (args.isEmpty() || '{' !in text) return text
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '{') {
                val close = text.indexOf('}', i + 1)
                val index = if (close > i + 1) text.substring(i + 1, close).toIntOrNull() else null
                if (index != null && index in args.indices) {
                    out.append(args[index]); i = close + 1; continue
                }
            }
            out.append(c); i++
        }
        return out.toString()
    }

    /** The file [tag] would be read from: the tag itself, its language alone, or English. */
    fun resolve(tag: String): String {
        val locale = Locale.forLanguageTag(tag.replace('_', '-'))
        val lang = when (locale.language) { "in" -> "id"; "iw" -> "he"; else -> locale.language }
        if (lang.isBlank() || lang == "en") return "en"
        if (lang == "zh") {
            val traditional = locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO") ||
                tag.equals("zh-TW", true)
            return if (traditional) "zh-TW" else "zh-CN"
        }
        return if (lang in TAGS) lang else "en"
    }

    // The phone sets the default locale from its configuration before calling use(""),
    // so this is the phone's own language there, and the computer's on the desktop.
    private fun systemTag(): String = Locale.getDefault().toLanguageTag()

    private fun load(context: Context, tag: String): Map<String, String> {
        val fromAssets = runCatching {
            val text = context.assets.open("i18n/$tag.json").bufferedReader().use { it.readText() }
            parse(text)
        }.getOrNull()
        if (fromAssets != null) return fromAssets
        val fromClasspath = loadClasspath(tag)
        if (fromClasspath.isNotEmpty()) return fromClasspath
        Log.w("Tr", "No translations for $tag")
        return emptyMap()
    }

    private fun loadClasspath(tag: String): Map<String, String> = runCatching {
        val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("i18n/$tag.json")
            ?: return emptyMap()
        parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }.getOrDefault(emptyMap())

    private fun parse(text: String): Map<String, String> {
        val json = JSONObject(text)
        return HashMap<String, String>(json.length() * 2).apply {
            json.keys().forEach { key -> json.optString(key).takeIf { it.isNotEmpty() }?.let { put(key, it) } }
        }
    }

    /** For tests: translations given directly. */
    fun useTable(tag: String, entries: Map<String, String>) {
        table = entries
        language = tag
        _languageFlow.value = tag
    }
}
