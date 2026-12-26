package com.voicevault.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Which server the app uses and who is signed in. Lives in private storage and is never backed up. */
class Session(context: Context) {
    data class State(val server: String? = null, val token: String? = null, val account: Account? = null)

    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    /** Disk-cache root for thumbnails and other explicitly cacheable, immutable server responses. */
    val cacheDirectory = java.io.File(context.cacheDir, "voicevault_http").apply { mkdirs() }
    private val _state = MutableStateFlow(
        State(
            server = prefs.getString("server", null),
            token = prefs.getString("token", null),
            account = prefs.getString("account", null)?.let { runCatching { Json.decodeFromString<Account>(it) }.getOrNull() },
        ),
    )
    val state: StateFlow<State> = _state.asStateFlow()
    val current get() = _state.value

    fun connect(server: String) = save(State(server = server))
    fun signIn(token: String, account: Account) = save(current.copy(token = token, account = account))
    fun signOut() = save(State(server = current.server))
    fun forgetServer() = save(State())

    private fun save(next: State) {
        prefs.edit {
            putString("server", next.server)
            putString("token", next.token)
            putString("account", next.account?.let { Json.encodeToString(it) })
        }
        _state.value = next
    }
}

class Preferences(context: Context) {
    private val prefs = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    /** Language tag such as "te-IN". Empty means the phone's own language. */
    val voiceLanguage = Preference(prefs.getString("voiceLanguage", "")!!) { prefs.edit { putString("voiceLanguage", it) } }
    val wifiOnly = Preference(prefs.getBoolean("wifiOnly", false)) { prefs.edit { putBoolean("wifiOnly", it) } }
    val gridView = Preference(prefs.getBoolean("gridView", true)) { prefs.edit { putBoolean("gridView", it) } }
    val sortOrder = Preference(prefs.enum("sortOrder", SortOrder.NEWEST)) { prefs.edit { putString("sortOrder", it.name) } }
    /** On by default, like an "OK Google" inside the app; listened for only while the app is visible. */
    val wakeWord = Preference(prefs.getBoolean("wakeWord", true)) { prefs.edit { putBoolean("wakeWord", it) } }

    /** Where files were saved last, offered again next time. */
    val lastFolder = Preference(prefs.getString("lastFolder", "")!!) { prefs.edit { putString("lastFolder", it) } }

    private inline fun <reified T : Enum<T>> SharedPreferences.enum(key: String, default: T): T =
        enumValues<T>().find { it.name == getString(key, null) } ?: default
}

class Preference<T>(initial: T, private val write: (T) -> Unit) {
    private val _flow = MutableStateFlow(initial)
    val flow: StateFlow<T> = _flow.asStateFlow()
    var value: T
        get() = _flow.value
        set(next) {
            write(next)
            _flow.value = next
        }
}

/**
 * Turns whatever people type or paste ("my-vault.vercel.app/", "https://…/api/health") into a bare address.
 * Plain http is only kept for computers on the same network, so passwords never cross the internet unencrypted.
 */
fun cleanServerAddress(typed: String): String? {
    val text = typed.trim()
    val local = Regex("""^(http://)?(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.).*""", RegexOption.IGNORE_CASE).matches(text)
    val url = (if ("://" in text) text else if (local) "http://$text" else "https://$text").toHttpUrlOrNull() ?: return null
    if ('.' !in url.host && url.host != "localhost") return null

    val scheme = if (local) url.scheme else "https"
    val builder = HttpUrl.Builder().scheme(scheme).host(url.host)
    if (url.port != HttpUrl.defaultPort(url.scheme)) builder.port(url.port)
    return builder.build().toString().trimEnd('/')
}
