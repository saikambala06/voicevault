package com.voicevault.app

import com.voicevault.app.data.Folder
import com.voicevault.app.data.cleanServerAddress
import com.voicevault.app.data.pathOf
import com.voicevault.app.ui.formatDuration
import com.voicevault.app.ui.formatSize
import com.voicevault.app.ui.suggestFolder
import com.voicevault.app.transfer.videoDate
import com.voicevault.app.voice.WakePhrases
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatAndSessionTest {
    @Test fun cleanServerAddressRequiresSecureInternetAndDropsApiPath() {
        assertEquals("https://my-vault.vercel.app", cleanServerAddress(" my-vault.vercel.app/api/health "))
        assertEquals("https://my-vault.vercel.app", cleanServerAddress("https://my-vault.vercel.app/"))
        assertEquals("https://my-vault.example", cleanServerAddress("http://my-vault.example"))
        assertNull(cleanServerAddress("not an address"))
    }

    @Test fun wakePhrasesOpenTheAssistantLikeOkGoogle() {
        // Said alone, any accepted phrase opens the assistant with no command attached.
        assertEquals("", WakePhrases.commandAfter("vault"))
        assertEquals("", WakePhrases.commandAfter("Vault!"))
        assertEquals("", WakePhrases.commandAfter("hey VoiceVault"))
        assertEquals("", WakePhrases.commandAfter("ok vault"))
        assertEquals("", WakePhrases.commandAfter("voicevault"))
        // Anything after the phrase becomes the assistant's first command.
        assertEquals("find god photos", WakePhrases.commandAfter("vault find god photos"))
        assertEquals("find god photos", WakePhrases.commandAfter("Hey VoiceVault, find god photos"))
        assertEquals("god photos", WakePhrases.commandAfter("voice vault god photos"))
        assertEquals("open settings", WakePhrases.commandAfter("okay vault open settings"))
        assertEquals("beach photos", WakePhrases.commandAfter("please vault beach photos"))
        assertEquals("app files", WakePhrases.commandAfter("open the vault app files"))
        // Ordinary sentences without the phrase must not open the assistant.
        assertNull(WakePhrases.commandAfter("find my beach photos"))
        assertNull(WakePhrases.commandAfter(""))
    }

    @Test fun localServersCanUseHttpButInternetCannot() {
        assertEquals("http://192.168.1.20:3000", cleanServerAddress("192.168.1.20:3000"))
        assertEquals("http://localhost:3000", cleanServerAddress("http://localhost:3000/api"))
        assertEquals("https://192.168.1.20", cleanServerAddress("https://192.168.1.20"))
    }

    @Test fun formatsFileSizesAndDurationsForPeople() {
        assertEquals("0 B", formatSize(0))
        assertEquals("1023 B", formatSize(1023))
        assertEquals("1 KB", formatSize(1024))
        assertEquals("1.5 MB", formatSize(1_572_864))
        assertEquals("0:09", formatDuration(9_000))
        assertEquals("1:00:01", formatDuration(3_601_000))
    }

    @Test fun folderPathsAndSuggestionsRespectTheOpenFolderAndFileType() {
        val photos = Folder("photos", "Photos")
        val trip = Folder("trip", "Trip", parentId = "photos")
        val documents = Folder("docs", "Documents")
        val all = listOf(photos, trip, documents)
        assertEquals(listOf(photos, trip), all.pathOf("trip"))
        assertEquals(trip, suggestFolder(all, "trip", "docs", listOf("video/mp4")))
        assertEquals(documents, suggestFolder(all, null, "missing", listOf("application/pdf")))
        assertEquals(photos, suggestFolder(all, null, "missing", listOf("image/jpeg")))
    }

    @Test fun readsVideoCaptureDatesInUtc() {
        assertEquals(Instant.parse("2026-12-22T08:30:00Z"), videoDate("20261222T083000.000Z"))
        assertNull(videoDate("not a date"))
    }
}
