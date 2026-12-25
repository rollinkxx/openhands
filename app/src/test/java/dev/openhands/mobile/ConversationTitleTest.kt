package dev.openhands.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationTitleTest {

    @Test
    fun trimsSurroundingWhitespace() {
        assertEquals("Rapat Anggaran", ConversationTitle.sanitize("  Rapat Anggaran \n"))
    }

    @Test
    fun collapsesRunsOfWhitespace() {
        assertEquals(
            "Perbaiki login di halaman utama",
            ConversationTitle.sanitize("Perbaiki   login\n\tdi  halaman utama"),
        )
    }

    @Test
    fun blankTitleHasNoName() {
        assertNull(ConversationTitle.sanitize(null))
        assertNull(ConversationTitle.sanitize(""))
        assertNull(ConversationTitle.sanitize("   \n\t "))
    }

    @Test
    fun longTitleIsCutWithAnEllipsis() {
        val long = "a".repeat(ConversationTitle.MAX_LENGTH + 25)
        val shown = ConversationTitle.truncate(long)
        assertEquals(ConversationTitle.MAX_LENGTH, shown.length)
        assertEquals("a".repeat(ConversationTitle.MAX_LENGTH - 1) + "\u2026", shown)
    }

    @Test
    fun titleAtTheLimitIsKeptWhole() {
        val exact = "b".repeat(ConversationTitle.MAX_LENGTH)
        assertEquals(exact, ConversationTitle.truncate(exact))
    }

    @Test
    fun cutNeverSplitsASurrogatePair() {
        val emoji = "\uD83D\uDE80"
        val long = "c".repeat(ConversationTitle.MAX_LENGTH - 2) + emoji + "tail"
        val shown = ConversationTitle.truncate(long)
        assertEquals("c".repeat(ConversationTitle.MAX_LENGTH - 2) + "\u2026", shown)
    }

    @Test
    fun missingTitleFallsBackToTheAppName() {
        assertEquals("OpenHands Mobile", ConversationTitle.display(null, "OpenHands Mobile"))
        assertEquals("OpenHands Mobile", ConversationTitle.display("   ", "OpenHands Mobile"))
    }

    @Test
    fun presentTitleWinsOverTheFallback() {
        assertEquals("Rapat Anggaran", ConversationTitle.display(" Rapat  Anggaran ", "OpenHands Mobile"))
    }
}
