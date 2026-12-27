package com.barelybooting.rip.sshkey

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

/** #11: the importer on good files, and on every kind of bad one. The file is untrusted input. */
class OpenSshKeyFileTest {
    private val seed = Ed25519Key.newSeed()

    private fun seedOf(r: KeyFileResult): ByteArray = (r as? KeyFileResult.Key ?: throw AssertionError("not a key: ${problem(r)}")).seed
    private fun problem(r: KeyFileResult): Any = (r as? KeyFileResult.Refused)?.problem ?: r::class.simpleName!!
    private fun refused(p: KeyFileProblem, file: ByteArray, pass: String? = null) =
        assertEquals(p, problem(OpenSshKeyFile.read(file, pass?.toByteArray())))

    @Test
    fun plainKey_isRead_alsoWithWindowsLineEndingsAndTextAround() {
        val f = KeyFiles.file(seed)
        assertArrayEquals(seed, seedOf(OpenSshKeyFile.read(f)))
        assertArrayEquals(seed, seedOf(OpenSshKeyFile.read(("note\r\n" + String(f).replace("\n", "\r\n") + "\r\n").toByteArray())))
    }

    @Test
    fun encryptedKey_asksForThePassphrase_thenOpens_inBothCiphers() {
        for (cipher in listOf("aes256-ctr", "aes256-cbc")) {
            val f = KeyFiles.file(seed, "päss phrase", cipher)
            assertEquals(KeyFileResult.NeedsPassphrase, OpenSshKeyFile.read(f))
            assertEquals(KeyFileResult.NeedsPassphrase, OpenSshKeyFile.read(f, ByteArray(0)))
            assertArrayEquals(seed, seedOf(OpenSshKeyFile.read(f, "päss phrase".toByteArray())), cipher)
            refused(KeyFileProblem.WRONG_PASSPHRASE, f, "pass phrase")
        }
    }

    @Test
    fun otherFiles_areNamed() {
        refused(KeyFileProblem.NOT_A_KEY, "hello".toByteArray())
        refused(KeyFileProblem.NOT_A_KEY, ByteArray(0))
        refused(KeyFileProblem.PUBLIC_KEY, PublicKeyLine.of(Ed25519Key.publicBlob(seed)).toByteArray())
        refused(KeyFileProblem.OLD_FORMAT, ("-----BEGIN RSA " + "PRIVATE KEY-----\nAAAA\n").toByteArray())
        refused(KeyFileProblem.OLD_FORMAT, "PuTTY-User-Key-File-3: ssh-ed25519\n".toByteArray())
        refused(KeyFileProblem.TOO_LARGE, ByteArray(OpenSshKeyFile.MAX_FILE_BYTES + 1))
    }

    @Test
    fun otherKeyTypes_areRefused_beforeAPassphraseIsAsked() {
        refused(KeyFileProblem.NOT_ED25519, KeyFiles.file(seed, type = "ssh-rsa"))
        refused(KeyFileProblem.NOT_ED25519, KeyFiles.file(seed, "p", type = "sk-ssh-ed25519@openssh.com"))
    }

    @Test
    fun unknownCipherOrHugeWorkFactor_isRefusedAtOnce() {
        refused(KeyFileProblem.UNSUPPORTED_ENCRYPTION, KeyFiles.file(seed, "p", "chacha20-poly1305@openssh.com"), "p")
        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            for (n in listOf(Int.MAX_VALUE, OpenSshKeyFile.MAX_ROUNDS + 1, 0, -1)) {
                refused(KeyFileProblem.UNSUPPORTED_ENCRYPTION, KeyFiles.file(seed, "p", claimedRounds = n), "p")
            }
        }
    }

    /** A file could otherwise show one public key and hold another private key. */
    @Test
    fun publicKeyThatIsNotThePrivateKeys_isRefused() {
        val other = Ed25519Key.publicBytes(Ed25519Key.newSeed())
        refused(KeyFileProblem.DAMAGED, KeyFiles.file(seed, outerPublic = other))
        refused(KeyFileProblem.DAMAGED, KeyFiles.file(seed, innerPublic = other))
        refused(KeyFileProblem.DAMAGED, KeyFiles.file(seed, keys = 2))
    }

    /** Every cut, and every length field blown up, ends in a refusal: no crash, no large allocation. */
    @Test
    fun cutOrCorruptFiles_neverCrash_andNeverGiveAnotherKey() {
        val body = KeyFiles.body(KeyFiles.file(seed))
        var refusals = 0
        for (n in 0 until body.size) {
            val r = OpenSshKeyFile.read(KeyFiles.armor(body.copyOf(n)))
            if (r is KeyFileResult.Key) assertArrayEquals(seed, r.seed) else refusals++
        }
        for (i in body.indices) for (v in listOf(0x7f, 0x80, 0xff)) {
            val r = OpenSshKeyFile.read(KeyFiles.armor(body.copyOf().also { it[i] = v.toByte() }))
            if (r is KeyFileResult.Key) assertArrayEquals(seed, r.seed) else refusals++
        }
        assertTrue(refusals > body.size, "only $refusals refusals; the loop tested nothing")
        val whole = String(KeyFiles.file(seed))
        refused(KeyFileProblem.DAMAGED, whole.substringBefore("-----END").toByteArray())
    }

    @Test
    fun publicKeyLine_isExact() {
        val line = PublicKeyLine.of(Ed25519Key.publicBlob(seed))
        assertTrue(PublicKeyLine.isPublicKeyLine(line), line)
        for (bad in listOf("", "$line\n", " $line", line.dropLast(1), line.replace("RIPley", "me@phone"), String(KeyFiles.file(seed)), "$line x")) {
            assertFalse(PublicKeyLine.isPublicKeyLine(bad), bad)
        }
    }

    /** RFC 8032, section 7.1, test 2: the signer and the public key are really Ed25519. */
    @Test
    fun ed25519_matchesTheRfcVector() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val s = hex("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb")
        assertArrayEquals(hex("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"), Ed25519Key.publicBytes(s))
        assertArrayEquals(
            hex("92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"),
            Ed25519Key.sign(s, hex("72")),
        )
    }
}
