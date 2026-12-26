package com.voicevault.app.transfer

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.voicevault.app.data.VaultFile
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One file on its way to the vault ([source] is set) or from it ([file] is set). */
@Serializable
data class Transfer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val size: Long = -1,
    val folderId: String? = null,
    val folderName: String = "",
    val note: String = "",
    val source: String? = null,
    val mime: String? = null,
    /** True for camera shots and shared copies that exist only for this upload. */
    val deleteSource: Boolean = false,
    val file: VaultFile? = null,
    val status: Status = Status.WAITING,
    val message: String? = null,
    /** Where a finished download was saved on the phone. */
    val savedTo: String? = null,
    /** The server's id for an upload in progress. */
    val uploadId: String? = null,
    /** The original is being fingerprinted before bytes can be sent securely. */
    val preparing: Boolean = false,
) {
    enum class Status { WAITING, RUNNING, DONE, FAILED }

    val isUpload get() = source != null
    val isOpen get() = status == Status.WAITING || status == Status.RUNNING
}

/** The transfer queue, oldest first. Every change is written to disk, so it survives the app being closed. */
class TransferStore(context: Context, databaseName: String? = "transfers.db") {
    private val db = Database(context, databaseName).writableDatabase
    private val json = Json { ignoreUnknownKeys = true }

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Transfer>> = _items.asStateFlow()

    private val _moved = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Bytes moved so far for each running transfer. Changes many times a second, so it is not written to disk. */
    val moved: StateFlow<Map<String, Long>> = _moved.asStateFlow()

    fun find(id: String) = _items.value.find { it.id == id }

    @Synchronized
    fun add(new: List<Transfer>) {
        inTransaction { new.forEach { db.insert(TABLE, null, row(it)) } }
        _items.update { it + new }
    }

    /** Takes the oldest waiting item and marks it as running, so two workers never pick the same one. */
    @Synchronized
    fun claimNext(): Transfer? {
        val next = _items.value.firstOrNull { it.status == Transfer.Status.WAITING } ?: return null
        edit(next.id) { copy(status = Transfer.Status.RUNNING, message = null) }
        return find(next.id)
    }

    @Synchronized
    fun edit(id: String, change: Transfer.() -> Transfer) {
        val changed = find(id)?.change() ?: return
        db.update(TABLE, row(changed), "id = ?", arrayOf(id))
        _items.update { items -> items.map { if (it.id == id) changed else it } }
        if (changed.status != Transfer.Status.RUNNING) _moved.update { it - id }
    }

    @Synchronized
    fun remove(match: (Transfer) -> Boolean) {
        val gone = _items.value.filter(match)
        inTransaction { gone.forEach { db.delete(TABLE, "id = ?", arrayOf(it.id)) } }
        _items.update { it - gone.toSet() }
    }

    fun progress(id: String, bytes: Long) = _moved.update { it + (id to bytes) }

    private fun load(): List<Transfer> = db.rawQuery("SELECT json FROM $TABLE ORDER BY rowid", null).use { rows ->
        buildList { while (rows.moveToNext()) runCatching { json.decodeFromString<Transfer>(rows.getString(0)) }.onSuccess(::add) }
    }.map {
        // Anything that was running when the app closed starts again. The server remembers what it already has.
        if (it.status == Transfer.Status.RUNNING) it.copy(status = Transfer.Status.WAITING) else it
    }

    private fun row(item: Transfer) = ContentValues().apply {
        put("id", item.id)
        put("json", json.encodeToString(item))
    }

    private fun inTransaction(work: () -> Unit) {
        db.beginTransaction()
        try {
            work()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private class Database(context: Context, name: String?) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL("CREATE TABLE $TABLE (id TEXT PRIMARY KEY, json TEXT NOT NULL)")
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        const val TABLE = "transfers"
    }
}
