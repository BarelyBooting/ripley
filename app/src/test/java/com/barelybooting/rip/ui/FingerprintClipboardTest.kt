package com.barelybooting.rip.ui

import com.barelybooting.rip.transport.sshFingerprint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Owner ruling D-036: the single clipboard write may only ever receive the host-key fingerprint string, never
 * credentials, private keys, authentication material or terminal contents.
 */
class FingerprintClipboardTest {

    @Test
    fun acceptsOnlyAWholeSha256Fingerprint() {
        val real = sshFingerprint(ByteArray(51) { it.toByte() })
        assertTrue(FingerprintClipboard.isFingerprint(real), real)
        val refused = listOf(
            "",
            "lab-throwaway-NOT-A-REAL-PASSWORD",                                     // a password
            // the body of an OpenSSH private key file; its header line is left out because the repo's secret check
            // (tools/check-no-secrets-staged.sh) refuses key headers in any committed file
            "b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZWQyNTUxOQ",
            "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl",  // a public key line
            "password: secret",                                                       // keyboard-interactive answer
            "[Main Menu] Command: ",                                                  // terminal contents
            real + "\nsecret",                                                        // fingerprint plus anything else
            "x" + real,
            real.dropLast(1),                                                         // truncated
            "MD5:" + real.removePrefix("SHA256:"),
            "SHA256:" + "A".repeat(42) + "=",                                         // padded form is not ours
        )
        refused.forEach { assertFalse(FingerprintClipboard.isFingerprint(it), "accepted: $it") }
    }

    /**
     * The write itself is behind the check: in FingerprintClipboard.copy the guard comes first and the one
     * setPrimaryClip writes the checked parameter and nothing else.
     */
    @Test
    fun theOneWriteIsBehindTheCheck() {
        var d = File(System.getProperty("user.dir")).absoluteFile
        while (!File(d, "app/src/main/AndroidManifest.xml").exists()) d = d.parentFile
        val text = File(d, "app/src/main/java/com/barelybooting/rip/ui/FingerprintClipboard.kt").readText()
        val body = text.substringAfter("fun copy(context: Context, fingerprint: String): Boolean {", "")
        assertTrue(body.isNotEmpty(), "copy(context, fingerprint) not found")
        val guard = body.indexOf("if (!isFingerprint(fingerprint)) return false")
        val write = body.indexOf("setPrimaryClip(")
        assertTrue(guard >= 0, "copy has no fingerprint check")
        assertTrue(write > guard, "the clipboard write is not behind the check")
        assertEquals(1, Regex("setPrimaryClip\\(").findAll(text).count(), "more than one clipboard write")
        assertTrue(body.contains("ClipData.newPlainText(\"SSH host key fingerprint\", fingerprint)"), "the write is not the checked fingerprint")
    }

    /** The clipboard is written in one place, called from one composable, with the dialog's fingerprint only. */
    @Test
    fun theOnlyCallerPassesTheDialogFingerprint() {
        var d = File(System.getProperty("user.dir")).absoluteFile
        while (!File(d, "app/src/main/AndroidManifest.xml").exists()) d = d.parentFile
        val src = File(d, "app/src/main/java")
        val calls = src.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .flatMap { f -> f.readLines().map { f.name to it.trim() } }
            .filter { (_, l) -> l.contains("FingerprintClipboard.copy(") }
            .toList()
        assertEquals(listOf("RipleyApp.kt" to "copied = FingerprintClipboard.copy(context, fingerprint)"), calls)
        val app = File(src, "com/barelybooting/rip/ui/RipleyApp.kt").readText()
        val uses = Regex("CopyFingerprint\\(([^)]*)\\)").findAll(app).map { it.groupValues[1] }.toList().sorted()
        // The definition plus the two dialogs: the unknown key's fingerprint and the changed key's new fingerprint.
        assertEquals(listOf("fingerprint: String", "p.fingerprint", "req.newFingerprint"), uses)
    }
}
