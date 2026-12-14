package com.barelybooting.rip.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * 0.9.0 (owner dispatch 2026-12-13, section 8; owner ruling D-036): the copy-fingerprint action. The only clipboard
 * use in the app, and write-only: it never reads the clipboard. ClosedSurfaceTest allows the clipboard tokens in this
 * file alone and checks that it only writes.
 *
 * D-036: the clipboard may only ever receive a host-key fingerprint. [copy] refuses anything that is not exactly an
 * OpenSSH SHA-256 fingerprint ("SHA256:" and 43 unpadded base64 characters, the form JSch and sshFingerprint() use),
 * so a password, a private key, authentication material or terminal text cannot reach the clipboard through it
 * (FingerprintClipboardTest).
 */
internal object FingerprintClipboard {
    private val SHA256_FINGERPRINT = Regex("^SHA256:[A-Za-z0-9+/]{43}$")

    /** True only for a complete SHA-256 host-key fingerprint. */
    fun isFingerprint(text: String): Boolean = SHA256_FINGERPRINT.matches(text)

    /** Puts exactly [fingerprint] on the clipboard if it is a fingerprint; returns false and copies nothing otherwise. */
    fun copy(context: Context, fingerprint: String): Boolean {
        if (!isFingerprint(fingerprint)) return false
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("SSH host key fingerprint", fingerprint))
        return true
    }
}
