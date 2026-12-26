package com.voicevault.app.data

import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Account(val id: String, val name: String, val email: String, val isOwner: Boolean = false)

@Serializable
data class SignedIn(val token: String, val user: Account)

@Serializable
data class Me(
    val user: Account,
    val usedBytes: Long = 0,
    val fileCount: Int = 0,
    val limitBytes: Long? = null,
    val signupsOpen: Boolean = false,
)

@Serializable
data class Health(
    val app: String = "",
    val ready: Boolean = false,
    val help: String? = null,
    val hasOwner: Boolean = true,
    val signupsOpen: Boolean = false,
)

@Serializable
data class Folder(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val fileCount: Int = 0,
    val bytes: Long = 0,
)

@Serializable
enum class FileKind {
    @SerialName("image") IMAGE,
    @SerialName("video") VIDEO,
    @SerialName("audio") AUDIO,
    @SerialName("document") DOCUMENT,
    @SerialName("other") OTHER;

    /** The name the server uses. */
    val key get() = name.lowercase()
}

@Serializable
data class VaultFile(
    val id: String,
    val name: String,
    val size: Long,
    val mime: String,
    val sha256: String,
    val savedAt: String,
    val folderId: String? = null,
    val kind: FileKind = FileKind.OTHER,
    val note: String = "",
    val takenAt: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val hasThumb: Boolean = false,
) {
    val savedTime: Instant get() = parseTime(savedAt) ?: Instant.EPOCH
    val takenTime: Instant? get() = takenAt?.let(::parseTime)
}

private fun parseTime(text: String): Instant? = runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

@Serializable
data class FilePage(val files: List<VaultFile>, val hasMore: Boolean = false)

@Serializable
data class AssistantCommand(
    val action: String = "unknown",
    val query: String = "",
    val folderName: String = "",
    /** The new name for rename commands; empty for everything else. */
    val newName: String = "",
)

@Serializable
data class SearchResult(
    /** How the server read the sentence, for example "Photos", "Last week", "goa". */
    val understood: List<String> = emptyList(),
    /** Set when nothing matched exactly and the search was loosened, or to explain deep matches. */
    val note: String? = null,
    /** True when Gemini translated a phrase that local matching could not understand. */
    val aiAssisted: Boolean = false,
    /** Ids of folders whose name matches. */
    val folders: List<String> = emptyList(),
    /** Concept words that deep search also matched, like krishna or temple for "god". */
    val related: List<String> = emptyList(),
    val files: List<VaultFile> = emptyList(),
)

@Serializable
data class NewUpload(
    val name: String,
    val mime: String,
    val size: Long,
    val sha256: String,
    val folderId: String? = null,
    val note: String = "",
    val takenAt: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    /** A small JPEG preview in Base64. The original is sent separately and untouched. */
    val thumb: String? = null,
)

@Serializable
data class UploadStart(
    val status: String,
    val id: String = "",
    val chunkSize: Int = 0,
    val received: List<Int> = emptyList(),
    val file: VaultFile? = null,
)

enum class SortOrder(val key: String) { NEWEST("newest"), OLDEST("oldest"), NAME("name"), LARGEST("largest") }
