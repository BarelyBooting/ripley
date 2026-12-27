package com.barelybooting.rip.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * sec-chain task 4: a tripwire for the capabilities BBS-controlled content must never reach: clipboard,
 * external app launches, process execution, file writes outside the known-hosts store, outbound connections
 * other than the session socket. This is a source scan, so it proves the code does not NAME these APIs, not
 * that no path reaches them by reflection or a dependency; it fails when someone adds one. Labelled JVM
 * (source scan) test. The native side has the same scan in tests/sec/check_native_surface.py.
 */
class ClosedSurfaceTest {

    private fun repoRoot(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            if (File(d, "app/src/main/AndroidManifest.xml").exists()) return d
            d = d.parentFile
        }
        throw AssertionError("repository root not found from ${System.getProperty("user.dir")}")
    }

    /** Tokens that must not appear anywhere in the app's Kotlin sources. */
    private val forbidden = listOf(
        "ClipboardManager", "ClipData", "LocalClipboard", "startActivity", "Intent(", "Intent.", "PendingIntent",
        "LocalUriHandler", "UriHandler", "Uri.parse", "WebView", "Runtime.getRuntime", "ProcessBuilder",
        "openFileOutput", "openFileInput", "getExternalFilesDir", "MediaStore", "contentResolver", "DownloadManager",
        "URL(", "openConnection", "HttpURLConnection", "DatagramSocket", "ServerSocket", "BroadcastReceiver", "sendBroadcast",
        "System.load(", "dlopen", "DexClassLoader", "Class.forName", "setJavaScriptEnabled",
    )

    /** File writes are allowed only in these files (known_hosts handling). */
    private val fileWriteTokens = listOf("FileOutputStream", "FileWriter", "writeText(", "writeBytes(", "createNewFile", "Files.write", "Files.move", "appendText(")
    private val fileWriteAllowed = setOf("transport/KnownHostsStore.kt", "transport/Connection.kt")

    /**
     * 0.9.0: the copy-fingerprint button (owner dispatch 2026-12-13, section 8) needs the clipboard. It is allowed in
     * this one file only, and only to write (setPrimaryClip); reading the clipboard stays closed everywhere.
     */
    private val clipboardTokens = setOf("ClipboardManager", "ClipData")
    private val clipboardAllowed = "ui/FingerprintClipboard.kt"
    private val clipboardReads = listOf("getPrimaryClip", "primaryClip", "getText(", "hasPrimaryClip", "addPrimaryClipChangedListener")

    /**
     * Paste (0.9.2): the one file that may read the clipboard, text only, never write it and never listen for changes.
     * Copying out of the scrollback view is Android's own text selection, so no app code writes terminal text.
     */
    private val pasteAllowed = "ui/TerminalClipboard.kt"

    /**
     * 0.9.1: app launches are allowed only in these files, and only to these fixed targets. Every toUri() in such a
     * file must be one of its targets, and each target must appear exactly once, so no BBS-supplied or other address
     * can reach a launch. #21: the Privacy policy link in About. #22: the report screen's email draft to the project
     * address and INHOPE's hotline page.
     */
    private val launchTokens = setOf("startActivity", "Intent(", "Intent.")
    private val launchAllowed = mapOf(
        "ui/PrivacyPolicyLink.kt" to listOf("AboutText.PRIVACY_POLICY_URL.toUri()"),
        "ui/ReportLaunch.kt" to listOf("ReportDraft.MAILTO.toUri()", "ReportText.HOTLINES_URL.toUri()"),
    )

    /** Returns "token in file" strings for the given source text. */
    private fun scan(rel: String, text: String): List<String> {
        val hits = ArrayList<String>()
        // Comments are not code, but they must not hide a call, so only // line comments are stripped.
        val code = text.lines().joinToString("\n") { it.substringBefore("//") }
        val targets = launchAllowed[rel]
        for (t in forbidden) {
            val allowed = (rel == clipboardAllowed && t in clipboardTokens) || (rel == pasteAllowed && t == "ClipboardManager") || (targets != null && t in launchTokens)
            if (code.contains(t) && !allowed) hits += "$t in $rel"
        }
        if (targets != null) {
            // Counted on the raw text: the // stripping above would cut a line at "https://" and hide its toUri().
            val uris = Regex("toUri\\(").findAll(text).count()
            val fixed = targets.map { Regex(Regex.escape(it)).findAll(text).count() }
            if (fixed.any { it != 1 } || uris != fixed.sum()) hits += "launch of an address that is not a fixed target in $rel"
        }
        if (rel == pasteAllowed) for (t in listOf("setPrimaryClip", "ClipData", "addPrimaryClipChangedListener", ".uri", ".intent", "coerceToText")) {
            if (code.contains(t)) hits += "$t in $rel"
        }
        if (rel == clipboardAllowed) for (t in clipboardReads) if (code.contains(t)) hits += "$t in $rel"
        if (rel !in fileWriteAllowed) for (t in fileWriteTokens) if (code.contains(t)) hits += "$t in $rel"
        return hits
    }

    @Test
    fun appSourcesNameNoClosedCapability() {
        val src = File(repoRoot(), "app/src/main/java")
        val files = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(files.size >= 15, "population too small: ${files.size} Kotlin files")
        val hits = files.flatMap { f -> scan(f.relativeTo(File(src, "com/barelybooting/rip")).path.replace('\\', '/'), f.readText()) }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun theScannerCatchesAPlantedCapability() {
        // Guard check: the scan must fail on code that does use a closed API.
        assertTrue(scan("ui/Evil.kt", "val c = context.getSystemService(ClipboardManager::class.java)").isNotEmpty())
        assertTrue(scan("ui/Evil.kt", "startActivity(Intent(Intent.ACTION_VIEW))").isNotEmpty())
        assertTrue(scan("protocol/Evil.kt", "File(p).writeText(x)").isNotEmpty())
        assertTrue(scan("transport/KnownHostsStore.kt", "FileOutputStream(tmp)").isEmpty())
        assertTrue(scan("ui/Fine.kt", "val x = 1 // ClipboardManager mentioned in a comment only").isEmpty())
        // The clipboard allowance is one file, write-only.
        assertTrue(scan("ui/FingerprintClipboard.kt", "cm.setPrimaryClip(ClipData.newPlainText(a, b)) as ClipboardManager").isEmpty())
        assertTrue(scan("ui/FingerprintClipboard.kt", "val t = cm.primaryClip").isNotEmpty())
        assertTrue(scan("ui/RipleyApp.kt", "cm.setPrimaryClip(ClipData.newPlainText(a, b))").isNotEmpty())
        // Paste: one file, read-only, text only.
        val read = "val cm = c.getSystemService(ClipboardManager::class.java); cm.primaryClip?.getItemAt(0)?.text"
        assertEquals(emptyList<String>(), scan("ui/TerminalClipboard.kt", read))
        assertTrue(scan("ui/TerminalScreen.kt", read).isNotEmpty())
        assertTrue(scan("ui/TerminalClipboard.kt", "$read; cm.setPrimaryClip(x)").isNotEmpty())
        assertTrue(scan("ui/TerminalClipboard.kt", "$read; cm.addPrimaryClipChangedListener(l)").isNotEmpty())
        assertTrue(scan("ui/TerminalClipboard.kt", "$read; item.coerceToText(c)").isNotEmpty())
        // #21: the Privacy policy launch, one file, one fixed address.
        val policy = "startActivity(Intent(Intent.ACTION_VIEW, AboutText.PRIVACY_POLICY_URL.toUri()))"
        assertTrue(scan("ui/PrivacyPolicyLink.kt", policy).isEmpty())
        assertTrue(scan("ui/AboutScreen.kt", policy).isNotEmpty())
        assertTrue(scan("ui/PrivacyPolicyLink.kt", "startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))").isNotEmpty())
        assertTrue(scan("ui/PrivacyPolicyLink.kt", policy + "\nstartActivity(Intent(Intent.ACTION_VIEW, other.toUri()))").isNotEmpty())
        assertTrue(scan("ui/PrivacyPolicyLink.kt", "startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s)))").isNotEmpty())
        assertTrue(scan("ui/PrivacyPolicyLink.kt", policy + "\nstartActivity(Intent(Intent.ACTION_VIEW, \"https://x.example\".toUri()))").isNotEmpty())
        assertTrue(scan("ui/PrivacyPolicyLink.kt", "val x = 1").isNotEmpty())
        // 0.9.1 (#22): launches for the report screen, in one file, to two fixed targets only.
        val email = "startActivity(Intent(Intent.ACTION_SENDTO, ReportDraft.MAILTO.toUri()).putExtra(Intent.EXTRA_TEXT, t))"
        val hotlines = "startActivity(Intent(Intent.ACTION_VIEW, ReportText.HOTLINES_URL.toUri()))"
        assertEquals(emptyList<String>(), scan("ui/ReportLaunch.kt", email + "\n" + hotlines))
        assertTrue(scan("ui/RipleyApp.kt", email).isNotEmpty())
        assertTrue(scan("ui/ReportLaunch.kt", "startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))").isNotEmpty())
        assertTrue(scan("ui/ReportLaunch.kt", email + "\nstartActivity(Intent(Intent.ACTION_VIEW, \"https://x.example\".toUri()))").isNotEmpty())
        assertTrue(scan("ui/ReportLaunch.kt", "startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s)))").isNotEmpty())
        assertTrue(scan("ui/ReportLaunch.kt", email + "\nstartActivity(Intent(Intent.ACTION_SENDTO, \"mailto:x@example.com\".toUri()))").isNotEmpty())
    }

    @Test
    fun manifestRequestsOnlyInternetAndExportsOnlyTheLauncherActivity() {
        val m = File(repoRoot(), "app/src/main/AndroidManifest.xml").readText()
        val perms = Regex("""<uses-permission\s+android:name="([^"]+)"""").findAll(m).map { it.groupValues[1] }.toList()
        assertEquals(listOf("android.permission.INTERNET"), perms)
        val actions = Regex("""<action\s+android:name="([^"]+)"""").findAll(m).map { it.groupValues[1] }.toList()
        assertEquals(listOf("android.intent.action.MAIN"), actions, "no deep-link or VIEW/SEND intent filter may be added")
        assertEquals(1, Regex("""android:exported="true"""").findAll(m).count())
        // 0.9.1 (#20): a provider block that only removes library entries from the merged manifest declares nothing.
        val declared = removalOnlyProvider.replace(m, "")
        assertTrue(!declared.contains("<provider") && !declared.contains("<receiver") && !declared.contains("<service"))
        // Guard check, both ways: a removal-only block is dropped, a block that adds or declares anything is not.
        val removal = """<provider android:name="androidx.startup.InitializationProvider" tools:node="merge">
            <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" tools:node="remove" /></provider>"""
        assertEquals("", removalOnlyProvider.replace(removal, ""))
        assertTrue(removalOnlyProvider.replace(removal.replace("tools:node=\"remove\"", "android:value=\"x\""), "").contains("<provider"))
        assertTrue(removalOnlyProvider.replace("""<provider android:name=".P" android:authorities="x" />""", "").contains("<provider"))
    }

    private val removalOnlyProvider =
        Regex("""<provider\b[^>]*tools:node="merge"[^>]*>\s*(?:<meta-data\b[^>]*tools:node="remove"[^>]*/>\s*)+</provider>""")

    @Test
    fun nativeSourcesRegisterNoUrlHandlerAndOpenNoFiles() {
        val cpp = File(repoRoot(), "app/src/main/cpp")
        val files = cpp.walkTopDown().filter { it.isFile && (it.extension == "c" || it.extension == "h") }.toList()
        assertTrue(files.size >= 6, "population too small: ${files.size} native files")
        val tokens = listOf("rip_set_url_handler", "fopen", "popen", "system(", "opendir", "socket(", "connect(", "dlopen", "execv", "__android_log")
        val hits = files.flatMap { f -> tokens.filter { f.readText().contains(it) }.map { t -> "$t in ${f.name}" } }
        assertEquals(emptyList<String>(), hits)
    }
}
