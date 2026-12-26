package com.voicevault.app.data

import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import kotlin.coroutines.resumeWithException

/** Every failure the rest of the app sees. The message is ready to show to the user. */
class ApiException(message: String, val status: Int = 0, val code: String = "") : IOException(message) {
    /** True when trying again later can work: no connection, a timeout, or a server that is briefly down. */
    val isTemporary get() = status == 0 || status == 408 || status == 429 || (status >= 500 && status != 507)
}

class Api(private val session: Session) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    /** Shared with image loading and video streaming. Our token is only ever sent to our own server. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .cache(Cache(session.cacheDirectory, 96L * 1024 * 1024))
        .followSslRedirects(false) // Never fall back from https to http.
        .addInterceptor { chain ->
            val request = chain.request()
            val (server, token) = session.current
            if (token != null && server != null && request.url.toString().startsWith("$server/")) {
                chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
            } else {
                chain.proceed(request)
            }
        }
        .build()

    // Accounts

    suspend fun health(server: String): Health {
        val health = parse<Health>(call(Request.Builder().url("$server/api/health").build()))
        if (health.app != "voicevault") throw ApiException("There is no VoiceVault server at this address.", 404)
        return health
    }

    suspend fun register(name: String, email: String, password: String): SignedIn =
        post("auth/register") { put("name", name); put("email", email); put("password", password) }

    suspend fun signIn(email: String, password: String): SignedIn =
        post("auth/login") { put("email", email); put("password", password) }

    suspend fun changePassword(current: String, new: String): SignedIn =
        post("auth/password") { put("currentPassword", current); put("newPassword", new) }

    suspend fun me(): Me = get("me")

    suspend fun allowSignups(open: Boolean) {
        send("PATCH", "settings", body { put("signupsOpen", open) })
    }

    // Folders

    suspend fun folders(): List<Folder> = get<FolderList>("folders").folders

    suspend fun createFolder(name: String, parentId: String?): Folder =
        post<FolderAnswer>("folders") { put("name", name); parentId?.let { put("parentId", it) } }.folder

    suspend fun renameFolder(id: String, name: String): Folder =
        parse<FolderAnswer>(send("PATCH", "folders/$id", body { put("name", name) })).folder

    suspend fun deleteFolder(id: String) {
        send("DELETE", "folders/$id")
    }

    // Files

    suspend fun files(folderId: String? = null, kind: FileKind? = null, sort: SortOrder = SortOrder.NEWEST, skip: Int = 0, limit: Int = 100): FilePage =
        get("files", "folder" to folderId, "kind" to kind?.key, "sort" to sort.key, "skip" to "$skip", "limit" to "$limit")

    suspend fun file(id: String): VaultFile = get<FileAnswer>("files/$id").file

    suspend fun editFile(id: String, name: String? = null, note: String? = null): VaultFile =
        parse<FileAnswer>(send("PATCH", "files/$id", body { name?.let { put("name", it) }; note?.let { put("note", it) } })).file

    suspend fun moveFiles(ids: Collection<String>, folderId: String) = bulk(ids, "move") { put("folderId", folderId) }

    suspend fun deleteFiles(ids: Collection<String>) = bulk(ids, "delete") {}

    private suspend fun bulk(ids: Collection<String>, action: String, extra: JsonObjectBuilder.() -> Unit) {
        ids.chunked(1000).forEach { batch ->
            send("POST", "files/bulk", body { put("action", action); putJsonArray("ids") { batch.forEach { add(it) } }; extra() })
        }
    }

    /** [heard] lists every way the recogniser understood the sentence, best first. */
    suspend fun interpretCommand(spoken: String): AssistantCommand =
        post("assistant/command") { put("spoken", spoken) }

    suspend fun search(heard: List<String>): SearchResult {
        val minutesFromUtc = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        return get("search", *heard.map { "q" to it }.toTypedArray(), "tz" to "$minutesFromUtc")
    }

    fun thumbUrl(file: VaultFile) = "${session.current.server}/api/files/${file.id}/thumb"

    // Uploads

    suspend fun startUpload(upload: NewUpload): UploadStart =
        parse(send("POST", "uploads", json.encodeToString(upload).toRequestBody(JSON)))

    suspend fun sendPiece(uploadId: String, number: Int, piece: ByteArray, onSent: (Int) -> Unit) {
        val request = Request.Builder()
            .url(url("uploads/$uploadId/chunks/$number"))
            .header("X-Chunk-SHA256", MessageDigest.getInstance("SHA-256").digest(piece).toHex())
            .put(PieceBody(piece, onSent))
            .build()
        call(request)
    }

    suspend fun completeUpload(uploadId: String): VaultFile = post<FileAnswer>("uploads/$uploadId/complete") {}.file

    suspend fun cancelUpload(uploadId: String) {
        send("DELETE", "uploads/$uploadId")
    }

    // Downloads

    /** Opens bytes [from]..[to] of the original. Blocking; used by the video player's own loading thread. */
    fun openPiece(fileId: String, from: Long, to: Long): InputStream {
        try {
            val response = http.newCall(pieceRequest(fileId, from, to)).execute()
            if (response.isSuccessful) return response.body.byteStream()
            throw response.use { problem(it, it.body.string()) }
        } catch (e: IOException) {
            throw explain(e)
        }
    }

    /** Reads bytes [from]..[to] of the original, reporting progress as they arrive. */
    suspend fun readPiece(fileId: String, from: Long, to: Long, onRead: (Int) -> Unit): ByteArray = withContext(Dispatchers.IO) {
        val response = execute(pieceRequest(fileId, from, to))
        response.use {
            if (!response.isSuccessful) throw problem(response, response.body.string())
            val piece = ByteArray((to - from + 1).toInt())
            var filled = 0
            try {
                val input = response.body.byteStream()
                while (filled < piece.size) {
                    val count = input.read(piece, filled, piece.size - filled)
                    if (count == -1) throw ApiException("The connection was interrupted.")
                    filled += count
                    onRead(filled)
                }
            } catch (e: IOException) {
                throw explain(e)
            }
            piece
        }
    }

    private fun pieceRequest(fileId: String, from: Long, to: Long) = Request.Builder()
        .url(url("files/$fileId/content"))
        .header("Range", "bytes=$from-$to")
        .header("Accept-Encoding", "identity") // The bytes must arrive exactly as stored.
        .build()

    // Plumbing

    private fun url(path: String) = (session.current.server ?: throw ApiException("Connect to your server first.", 400)) + "/api/$path"

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String?>): T {
        val url = url(path).toHttpUrl().newBuilder()
        query.forEach { (name, value) -> if (value != null) url.addQueryParameter(name, value) }
        return parse(call(Request.Builder().url(url.build()).build()))
    }

    private suspend inline fun <reified T> post(path: String, noinline fields: JsonObjectBuilder.() -> Unit): T =
        parse(send("POST", path, body(fields)))

    private suspend fun send(method: String, path: String, body: RequestBody? = null): String =
        call(Request.Builder().url(url(path)).method(method, body).build())

    private fun body(fields: JsonObjectBuilder.() -> Unit) = buildJsonObject(fields).toString().toRequestBody(JSON)

    private inline fun <reified T> parse(text: String): T = try {
        json.decodeFromString<T>(text)
    } catch (_: IllegalArgumentException) {
        throw ApiException("There is no VoiceVault server at this address.", 404)
    }

    private suspend fun call(request: Request): String = withContext(Dispatchers.IO) {
        try {
            execute(request).use { response ->
                if (response.request.url.host == "vercel.com") throw ApiException(PROTECTED, 401) // Sent to Vercel's own login page.
                val text = response.body.string()
                if (response.isSuccessful) text else throw problem(response, text)
            }
        } catch (e: IOException) {
            throw explain(e)
        }
    }

    private suspend fun execute(request: Request): Response = try {
        suspendCancellableCoroutine { waiting ->
            val call = http.newCall(request)
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) = waiting.resume(response) { _, late, _ -> late.close() }
            })
        }
    } catch (e: IOException) {
        throw explain(e)
    }

    private fun problem(response: Response, text: String): ApiException {
        val error = runCatching { json.decodeFromString<ErrorAnswer>(text).error }.getOrNull()
        // Ignore answers to requests sent with an older token, for example just after a password change.
        val token = response.request.header("Authorization")?.removePrefix("Bearer ")
        if (error?.code == "signed_out" && token == session.current.token) {
            session.signOut()
            http.cache?.evictAll()
        }
        val message = error?.message ?: when (response.code) {
            401, 403 -> PROTECTED
            404 -> "There is no VoiceVault server at this address."
            in 500..599 -> "The server had a problem. Try again in a moment."
            else -> "The server gave an unexpected answer (${response.code})."
        }
        return ApiException(message, response.code, error?.code.orEmpty())
    }

    private fun explain(e: IOException): ApiException = when (e) {
        is ApiException -> e
        is UnknownHostException -> ApiException("Can't find the server. Check your internet connection and the server address.")
        is SocketTimeoutException -> ApiException("The server took too long to answer.")
        is SSLException -> ApiException("Couldn't make a secure connection to the server.")
        else -> ApiException("The connection was interrupted.")
    }

    @Serializable private class ErrorAnswer(val error: Detail) {
        @Serializable class Detail(val code: String, val message: String)
    }
    @Serializable private class FolderList(val folders: List<Folder>)
    @Serializable private class FolderAnswer(val folder: Folder)
    @Serializable private class FileAnswer(val file: VaultFile)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        const val PROTECTED = "Vercel is protecting this address. Use the project's main address, like my-vault.vercel.app."
    }
}

/** Sends a piece in small steps so the progress bar moves on slow connections. */
private class PieceBody(private val piece: ByteArray, private val onSent: (Int) -> Unit) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = piece.size.toLong()
    override fun writeTo(sink: BufferedSink) {
        var sent = 0
        while (sent < piece.size) {
            val step = minOf(64 * 1024, piece.size - sent)
            sink.write(piece, sent, step)
            sink.flush()
            sent += step
            onSent(sent)
        }
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
