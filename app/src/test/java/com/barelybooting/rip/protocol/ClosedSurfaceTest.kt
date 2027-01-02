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
    private val fileWriteTokens = listOf("FileOutputStream", "FileWriter", "writeText(", "writeBytes(", "createNewFile", "Files.write", "Files.move", "appendText(",
        "RandomAccessFile", ".outputStream(", "createTempFile", "renameTo(")
    private val fileWriteAllowed = setOf("transport/KnownHostsStore.kt", "transport/Connection.kt")

    /**
     * 1.0: unfinished downloads, in one file and one folder of the app's own storage. Every path is the folder plus a
     * hash ([PartialFiles.nameOf]) or a name Android makes up, so nothing the board sent can choose where a write goes.
     */
    private val partialsAllowed = "session/PartialFiles.kt"
    private val partialTokens = setOf("FileOutputStream", "createTempFile", "renameTo(")
    private val partialPaths = mapOf(
        "File(" to listOf("File(dir, nameOf(host, key) + KEPT)"),
        "FileOutputStream(" to listOf("FileOutputStream(file, true)", "FileOutputStream(file, true)"),
        "createTempFile(" to listOf("createTempFile(\"new\", RUNNING, dir)"),
        "renameTo(" to listOf("renameTo(keptAs)"),
    )

    private fun partialHits(rel: String, code: String): List<String> {
        if (rel != partialsAllowed) return emptyList()
        return partialPaths.filter { (call, forms) ->
            val seen = Regex("\\b" + Regex.escape(call) + "[^\n]*").findAll(code).map { it.value }.toList()
            // As many calls as there are allowed forms, and each begins with one of them.
            seen.size != forms.size || !seen.all { s -> forms.any { s.startsWith(it) } }
        }.keys.map { "$it on a path that is not the partial downloads' own in $rel" }
    }

    /**
     * 1.0: the folder a person chose for a batch, in one file. One use of the resolver, in exactly this form: a new
     * document directly in that folder. No listing, reading or deleting there, and no other address is built.
     */
    private val folderAllowed = "session/PickedFolder.kt"
    private val folderCall = "DocumentsContract.createDocument(context.contentResolver, " +
        "DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),\"application/octet-stream\", name,)"

    private fun folderHits(rel: String, code: String): List<String> {
        if (rel != folderAllowed) return emptyList()
        val c = code.filterNot { it.isWhitespace() }
        val rest = c.replaceFirst(folderCall.filterNot { it.isWhitespace() }, "").replaceFirst("importandroid.provider.DocumentsContract", "")
        val foreign = listOf("DocumentsContract", "contentResolver", "Uri.", "toUri(", "takePersistable", "query(").filter { it in rest.replace("importandroid.net.Uri", "") }
        return if (rest == c) listOf("no new-document call in $rel") else foreign.map { "$it besides the one new-document call in $rel" }
    }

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

    /**
     * #11: the share sheet, for the SSH public key line, in one file. Exactly one launch, in exactly this form, behind
     * the check that the text is a public key line and nothing else.
     */
    private val shareAllowed = "ui/SshKeyShare.kt"
    private val shareGuard = "if (!PublicKeyLine.isPublicKeyLine(line)) return false"
    private val shareCall = "context.startActivity(Intent.createChooser(" +
        "Intent(Intent.ACTION_SEND).setType(\"text/plain\").putExtra(Intent.EXTRA_TEXT,line),null)"

    /**
     * #11: the content resolver, for the key file the user picked, in one file. Exactly one use, which opens that file
     * for reading; writing, querying and keeping access to it stay closed.
     */
    private val pickedFileAllowed = "ui/SshKeyImport.kt"
    private val pickedFileCall = "context.contentResolver.openInputStream(uri)"

    /**
     * #6: the content resolver, for the fonts and icons the user picked, in one file. Exactly two uses: the picked file's
     * display name, and opening it for reading. Their picker is the one that opens several files, in one other file.
     */
    private val ripFileAllowed = "ui/RipFileImport.kt"
    private val ripFileNameCall = "context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)"
    private val ripPickerAllowed = "ui/RipFilesScreen.kt"

    /** The extra rules of the two #11 files and the #6 one. Compared without white space, so formatting does not matter. */
    private fun scanKeyFiles(rel: String, code: String): List<String> {
        val c = code.filterNot { it.isWhitespace() }
        fun count(s: String) = Regex(Regex.escape(s.filterNot { it.isWhitespace() })).findAll(c).count()
        val hits = ArrayList<String>()
        if (rel == shareAllowed) {
            val fixed = count(shareCall) == 1 && count("startActivity") == 1 && count("Intent(") == 1 && count("putExtra") == 1
            if (!fixed || count(shareGuard) != 1 || c.indexOf(shareGuard.filterNot { it.isWhitespace() }) > c.indexOf("startActivity")) {
                hits += "a launch that is not the guarded public key share in $rel"
            }
        }
        if (rel == pickedFileAllowed && (count(pickedFileCall) != 1 || count("contentResolver") != 1)) {
            hits += "a content resolver use that is not the one read in $rel"
        }
        if (rel == ripFileAllowed && (count(pickedFileCall) != 1 || count(ripFileNameCall) != 1 || count("contentResolver") != 2)) {
            hits += "a content resolver use that is not the name or the one read in $rel"
        }
        return hits
    }

    /**
     * #9 (ZMODEM): the content resolver is allowed in this one file, for documents the user chose in the system picker.
     * It may only open and query them, and delete a partial one; it may not build an address, insert, or keep a lasting
     * permission. The file-write tokens above stay forbidden there too. The picker itself is opened from one file.
     */
    private val sessionServiceAllowed = "session/SessionService.kt"
    private val documentsAllowed = "session/TransferFiles.kt"
    private val documentTokens = listOf("DocumentsContract", "openFileDescriptor", "openOutputStream", "openInputStream", "ParcelFileDescriptor", "ContentResolver")
    private val documentCalls = setOf("openFileDescriptor", "query")
    private val documentNever = listOf("toUri(", "Uri.", "Uri(", "takePersistable", "FLAG_GRANT")
    private val pickerAllowed = "ui/TransferDialogs.kt"
    private val keyPickerAllowed = "ui/SshKeyScreen.kt"

    /** 1.0: the session file is only ever created; the board-list backup is created and read back. */
    private val sessionFilePickerAllowed = "ui/SessionLogControls.kt"
    private val backupPickerAllowed = "ui/BackupScreen.kt"

    /** 1.0.12: the BBS list file is only ever opened and read. */
    private val listPickerAllowed = "ui/BbsListScreen.kt"
    private val listReaderAllowed = "session/BbsListViewModel.kt"

    /** 1.0: the classes that may hold the one way to documents, [documentsAllowed]. */
    private val documentUsers = setOf("session/SessionViewModel.kt", "session/BackupViewModel.kt", listReaderAllowed, documentsAllowed)
    private val folderPickerAllowed = "ui/FolderPicker.kt"
    private val pickerTokens = listOf("CreateDocument", "OpenDocument", "OpenMultipleDocuments", "ActivityResultContracts", "GetContent")

    private fun documentHits(rel: String, code: String): List<String> {
        val hits = ArrayList<String>()
        // Which pickers a file may open: the transfer dialogs those for documents, the folder picker (1.0) that one, the key import (#11) only the one that opens a file.
        val pickers = when (rel) {
            pickerAllowed -> setOf("CreateDocument", "OpenDocument", "OpenMultipleDocuments")
            folderPickerAllowed -> setOf("OpenDocumentTree")
            backupPickerAllowed -> setOf("CreateDocument", "OpenDocument")
            keyPickerAllowed, listPickerAllowed -> setOf("OpenDocument")
            sessionFilePickerAllowed -> setOf("CreateDocument")
            ripPickerAllowed -> setOf("OpenMultipleDocuments")
            else -> null
        }
        if (rel !in documentUsers && Regex("""\bTransferFiles\(""").containsMatchIn(code)) hits += "TransferFiles in $rel"
        if (pickers == null) for (t in pickerTokens) if (code.contains(t)) hits += "$t in $rel"
        if (pickers != null) for (m in Regex("""ActivityResultContracts\.(\w+)""").findAll(code)) {
            if (m.groupValues[1] !in pickers) hits += "${m.value} in $rel"
        }
        // The list view model reads through TransferFiles and never writes: no sink.
        if (rel == listReaderAllowed && ".sink(" in code) hits += "a document written in $rel"
        // #11: the one openInputStream of the picked key file, counted in scanKeyFiles.
        val keyImport = if (rel == pickedFileAllowed || rel == ripFileAllowed) setOf("openInputStream") else emptySet()
        if (rel != documentsAllowed) {
            val folder = if (rel == folderAllowed) setOf("DocumentsContract") else emptySet() // counted in folderHits
            for (t in documentTokens) if (code.contains(t) && t !in keyImport && t !in folder) hits += "$t in $rel"
            return hits
        }
        for (t in documentNever) if (code.contains(t)) hits += "$t in $rel"
        // The resolver is reached through one property and used only as resolver.<allowed call>(uri, ...).
        if (Regex("contentResolver").findAll(code).count() != 1 || !code.contains("private val resolver get() = context.contentResolver\n")) {
            hits += "contentResolver outside its one property in $rel"
        }
        for (m in Regex("""\bresolver\b(?! get\(\))(.{0,40})""").findAll(code)) {
            val call = Regex("""^\??\.(\w+)\(uri,""").find(m.groupValues[1])?.groupValues?.get(1)
            val deletes = code.substring(0, m.range.first).endsWith("DocumentsContract.deleteDocument(") && m.groupValues[1].startsWith(", uri)")
            if (call !in documentCalls && !deletes) hits += "resolver use '${m.value}' in $rel"
        }
        for (m in Regex("""DocumentsContract\.(\w+)""").findAll(code)) if (m.groupValues[1] != "deleteDocument") hits += "${m.value} in $rel"
        return hits
    }

    /** Returns "token in file" strings for the given source text. */
    private fun scan(rel: String, text: String): List<String> {
        val hits = ArrayList<String>()
        // Comments are not code, but they must not hide a call, so only // line comments are stripped.
        val code = text.lines().joinToString("\n") { it.substringBefore("//") }
        val targets = launchAllowed[rel]
        for (t in forbidden) {
            val allowed = (rel == clipboardAllowed && t in clipboardTokens) || (targets != null && t in launchTokens) ||
                (rel == pasteAllowed && t == "ClipboardManager") || (rel == sessionServiceAllowed && (t == "Intent(" || t == "Intent." || t == "PendingIntent")) ||
                (rel == shareAllowed && t in launchTokens) || ((rel == pickedFileAllowed || rel == ripFileAllowed) && t == "contentResolver") ||
                ((rel == documentsAllowed || rel == folderAllowed) && t == "contentResolver")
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
        hits += scanKeyFiles(rel, code)
        if (rel == sessionServiceAllowed) {
            // Every Intent starts or stops the service itself, and the one PendingIntent opens RIPley.
            val own = Regex.escape("Intent(context, SessionService::class.java)")
            if (Regex("""\bIntent[(.]""").findAll(code).count() != Regex(own).findAll(code).count()) hits += "a foreign Intent in $rel"
            val opens = "PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)"
            if (Regex("""PendingIntent\.get""").findAll(code).count() != 1 || !code.contains(opens)) hits += "a PendingIntent that does not open RIPley in $rel"
        }
        if (rel == clipboardAllowed) for (t in clipboardReads) if (code.contains(t)) hits += "$t in $rel"
        val partial = if (rel == partialsAllowed) partialTokens else emptySet()
        if (rel !in fileWriteAllowed) for (t in fileWriteTokens) if (code.contains(t) && t !in partial) hits += "$t in $rel"
        hits += partialHits(rel, code)
        hits += folderHits(rel, code)
        return hits + documentHits(rel, code)
    }

    @Test
    fun theSessionServiceMayOnlyNameItselfAndOpenRipley() {
        val opens = "PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)\n"
        val ok = "context.startService(Intent(context, SessionService::class.java))\n$opens"
        val here = "session/SessionService.kt"
        assertEquals(emptyList<String>(), scan(here, ok))
        assertTrue(scan("session/SessionViewModel.kt", ok).isNotEmpty())
        for (bad in listOf("Intent(Intent.ACTION_VIEW)", "Intent(context, Other::class.java)", "PendingIntent.getBroadcast(a, 0, b, 0)", "startActivity(i)", "ClipboardManager"))
            assertTrue(scan(here, ok + bad + "\n").isNotEmpty(), bad)
        assertTrue(scan(here, ok.replace("getLaunchIntentForPackage(packageName)", "getLaunchIntentForPackage(other)")).isNotEmpty())
    }

    @Test
    fun theDocumentAllowanceIsOneFileAndItsPickerAnother() {
        val ok = """
            private val resolver get() = context.contentResolver
            fun a(uri: Uri) = resolver.openFileDescriptor(uri, "r")
            fun b(uri: Uri) = resolver.query(uri, null, null, null, null)
            fun c(uri: Uri) = DocumentsContract.deleteDocument(resolver, uri)
        """.trimIndent() + "\n"
        val here = "session/TransferFiles.kt"
        assertEquals(emptyList<String>(), scan(here, ok))
        assertTrue(scan("session/SessionViewModel.kt", ok).isNotEmpty())
        assertTrue(scan("protocol/ZmodemReceiver.kt", "val f = resolver.openFileDescriptor(uri, m)").isNotEmpty())
        for (bad in listOf(
            "val x = resolver.insert(uri, v)", "val x = resolver.delete(uri, null, null)", "resolver.takePersistableUriPermission(uri, 1)",
            "val x = resolver.openFileDescriptor(other, \"w\")", "val u = Uri.fromFile(f)", "val u = name.toUri()", "val r = resolver",
            "val x = context.contentResolver.delete(uri, null, null)", "FileOutputStream(f)", "File(p).writeBytes(b)",
            "DocumentsContract.buildDocumentUri(a, b)", "startActivity(i)", "MediaStore.Downloads", "with(resolver) { insert(uri, v) }",
        )) assertTrue(scan(here, ok + bad + "\n").isNotEmpty(), bad)
        val picker = "rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(\"application/octet-stream\"))"
        assertEquals(emptyList<String>(), scan("ui/TransferDialogs.kt", picker))
        assertTrue(scan("ui/TerminalScreen.kt", picker).isNotEmpty())
        val keyPicker = "rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument())"
        assertEquals(emptyList<String>(), scan("ui/SshKeyScreen.kt", "import androidx.activity.result.contract.ActivityResultContracts\n$keyPicker"))
        assertTrue(scan("ui/SshKeyScreen.kt", picker).isNotEmpty())
        assertTrue(scan("ui/SshKeyImport.kt", keyPicker).isNotEmpty())
        assertTrue(scan("ui/TransferDialogs.kt", "ActivityResultContracts.OpenDocumentTree()").isNotEmpty())
        assertTrue(scan("ui/TransferDialogs.kt", "context.contentResolver").isNotEmpty())
    }

    /** 1.0: the session file and the board-list backup, both ways. */
    @Test
    fun theSessionFileAndBackupPickersAreOneFileEach() {
        val create = "rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(\"text/plain\"))"
        val open = "rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument())"
        assertEquals(emptyList<String>(), scan("ui/SessionLogControls.kt", create))
        assertTrue(scan("ui/SessionLogControls.kt", open).isNotEmpty(), "a session file is never read back")
        assertEquals(emptyList<String>(), scan("ui/BackupScreen.kt", "$create\n$open"))
        for (f in listOf("ui/SettingsScreen.kt", "ui/QuickTextUi.kt", "session/SessionLog.kt", "session/BackupViewModel.kt", "data/BoardBackup.kt")) {
            assertTrue(scan(f, create).isNotEmpty(), f)
            assertTrue(scan(f, open).isNotEmpty(), f)
        }
        val others = listOf(
            "ActivityResultContracts.OpenDocumentTree()", "ActivityResultContracts.OpenMultipleDocuments()", "context.contentResolver",
            "startActivity(i)", "File(p).writeText(x)", "TransferFiles(app)",
        )
        for (f in listOf("ui/SessionLogControls.kt", "ui/BackupScreen.kt")) for (bad in others) {
            assertTrue(scan(f, "$create\n$bad").isNotEmpty(), "$f $bad")
        }
        val use = "private val files = TransferFiles(application)"
        assertEquals(emptyList<String>(), scan("session/BackupViewModel.kt", use))
        assertTrue(scan("session/SessionLog.kt", use).isNotEmpty())
        assertTrue(scan("session/BackupViewModel.kt", "context.contentResolver.openInputStream(uri)").isNotEmpty())
    }

    /** 1.0.12: one file opens the picker, one reads the document, and nothing about it can write, launch or connect. */
    @Test
    fun theBbsListIsOnePickerAndOneReader() {
        val open = "rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument())"
        assertEquals(emptyList<String>(), scan(listPickerAllowed, open))
        val use = "private val files = TransferFiles(application)\nval f = files.source(uri)"
        assertEquals(emptyList<String>(), scan(listReaderAllowed, use))
        for (bad in listOf("ActivityResultContracts.CreateDocument(t)", "ActivityResultContracts.OpenDocumentTree()", "startActivity(i)", "s.toUri(); Uri.parse(s)", "TransferFiles(app)")) {
            assertTrue(scan(listPickerAllowed, "$open\n$bad").isNotEmpty(), bad)
        }
        for (bad in listOf("files.sink(uri)", open, "context.contentResolver", "File(p).writeBytes(b)", "URL(s)", "startActivity(i)")) {
            assertTrue(scan(listReaderAllowed, "$use\n$bad").isNotEmpty(), bad)
        }
        for (f in listOf("data/BbsList.kt", "data/BbsListFile.kt", "ui/HomeScreen.kt")) {
            assertTrue(scan(f, open).isNotEmpty(), f)
            assertTrue(scan(f, use).isNotEmpty(), f)
        }
    }

    /** 1.0: both ways for each of the three allowances of the file transfers. */
    @Test
    fun theTransferAllowancesAreOneFileAndOneShapeEach() {
        val here = partialsAllowed
        val ok = """
            private fun kept(key: PartialKey) = File(dir, nameOf(host, key) + KEPT)
            Copy(File.createTempFile("new", RUNNING, dir), kept(key), isKept = false)
            private fun open() = BufferedOutputStream(FileOutputStream(file, true), 64)
            FileOutputStream(file, true).use { it.channel.truncate(length) }
            file.renameTo(keptAs)
        """.trimIndent() + "\n"
        assertEquals(emptyList<String>(), scan(here, ok))
        assertTrue(scan("session/FileTransfer.kt", ok).isNotEmpty())
        for (bad in listOf(
            "File(dir, name)", "File(key.rawName.decodeToString())", "FileOutputStream(other)", "File(p).writeBytes(b)",
            "RandomAccessFile(f, \"rw\")", "f.outputStream()", "file.renameTo(other)", "File.createTempFile(name, RUNNING, dir)",
        )) assertTrue(scan(here, ok + bad + "\n").isNotEmpty(), bad)
        assertTrue(scan(here, ok.replace("nameOf(host, key)", "key.name")).isNotEmpty())

        val folder = "import android.net.Uri\nimport android.provider.DocumentsContract\nval made = $folderCall\n"
        assertEquals(emptyList<String>(), scan(folderAllowed, folder))
        assertTrue(scan("session/TransferFiles.kt", folder).isNotEmpty())
        assertTrue(scan(folderAllowed, "val x = 1").isNotEmpty())
        for (bad in listOf(
            "val made = $folderCall", "DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)", "DocumentsContract.deleteDocument(r, tree)",
            "context.contentResolver.query(tree, null, null, null)", "context.contentResolver.takePersistableUriPermission(tree, 1)",
            "Uri.parse(s)", "name.toUri()", "resolver.openFileDescriptor(tree, m)", "FileOutputStream(f)",
        )) assertTrue(scan(folderAllowed, folder + bad + "\n").isNotEmpty(), bad)

        val tree = "rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree())"
        assertEquals(emptyList<String>(), scan(folderPickerAllowed, tree))
        assertTrue(scan("ui/TransferDialogs.kt", tree).isNotEmpty())
        assertTrue(scan(folderPickerAllowed, tree.replace("OpenDocumentTree", "OpenDocument")).isNotEmpty())
        val several = "rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments())"
        assertEquals(emptyList<String>(), scan("ui/TransferDialogs.kt", several))
        assertTrue(scan("ui/TerminalScreen.kt", several).isNotEmpty())
        assertTrue(scan("ui/SshKeyScreen.kt", several).isNotEmpty())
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

    /** #11: both allowances, both ways: the real shape passes in its own file, anything else fails. */
    @Test
    fun theSshKeyAllowancesAreOneFileAndOneCallEach() {
        val launch = "context.startActivity(\n  Intent.createChooser(Intent(Intent.ACTION_SEND).setType(\"text/plain\").putExtra(Intent.EXTRA_TEXT, line), null),\n)"
        val share = "$shareGuard\n$launch"
        assertEquals(emptyList<String>(), scan("ui/SshKeyShare.kt", share))
        assertTrue(scan("ui/SshKeyScreen.kt", share).isNotEmpty(), "another file")
        assertTrue(scan("ui/SshKeyShare.kt", launch).isNotEmpty(), "no guard")
        assertTrue(scan("ui/SshKeyShare.kt", "$launch\n$shareGuard").isNotEmpty(), "guard after the launch")
        assertTrue(scan("ui/SshKeyShare.kt", "$share\n$launch").isNotEmpty(), "a second launch")
        assertTrue(scan("ui/SshKeyShare.kt", share.replace("EXTRA_TEXT, line", "EXTRA_TEXT, seed")).isNotEmpty(), "other text")
        assertTrue(scan("ui/SshKeyShare.kt", "$share\nIntent(Intent.ACTION_VIEW)").isNotEmpty(), "another intent")
        assertTrue(scan("ui/SshKeyShare.kt", "$share\nUri.parse(s)").isNotEmpty(), "an address")
        assertTrue(scan("ui/SshKeyShare.kt", "").isNotEmpty(), "the allowance is not used")

        val read = "context.contentResolver.openInputStream(uri)?.use { readCapped(it, n) }"
        assertEquals(emptyList<String>(), scan("ui/SshKeyImport.kt", read))
        assertTrue(scan("ui/SshKeyScreen.kt", read).isNotEmpty(), "another file")
        assertTrue(scan("ui/SshKeyImport.kt", "$read\n$read").isNotEmpty(), "a second read")
        for (other in listOf("openOutputStream(uri)", "query(uri, null, null, null)", "takePersistableUriPermission(uri, 1)")) {
            assertTrue(scan("ui/SshKeyImport.kt", "context.contentResolver.$other").isNotEmpty(), other)
            assertTrue(scan("ui/SshKeyImport.kt", "$read\ncontext.contentResolver.$other").isNotEmpty(), other)
        }
        assertTrue(scan("ui/SshKeyImport.kt", "$read\nFile(p).writeBytes(x)").isNotEmpty(), "keeping a copy")
    }

    /** #6: the allowance both ways: the two calls and the picker pass in their own files, anything else fails. */
    @Test
    fun theRipFileAllowanceIsTwoCallsAndOnePicker() {
        val here = "ui/RipFileImport.kt"
        val name = "$ripFileNameCall?.use { it.getString(0) }"
        val read = "context.contentResolver.openInputStream(uri)?.use { readCapped(it, n) }"
        assertEquals(emptyList<String>(), scan(here, "$name\n$read"))
        for (other in listOf("ui/RipFilesScreen.kt", "session/RipFilesViewModel.kt", "data/RipFilesStore.kt", "ui/SshKeyImport.kt")) {
            assertTrue(scan(other, "$name\n$read").isNotEmpty(), other)
        }
        for (bad in listOf(
            read, name, "$name\n$read\n$read", "$name\n$name\n$read", "$name\n$read\nval r = context.contentResolver",
            "$name\n${read.replace("(uri)", "(other)")}", "${name.replace("DISPLAY_NAME", "SIZE")}\n$read",
            "$name\n$read\ncontext.contentResolver.delete(uri, null, null)", "$name\n$read\ncontext.contentResolver.openOutputStream(uri)",
            "$name\n$read\ncontext.contentResolver.takePersistableUriPermission(uri, 1)", "$name\n$read\nFile(p).writeBytes(b)",
            "$name\n$read\nUri.parse(s)", "$name\n$read\nstartActivity(i)",
        )) assertTrue(scan(here, bad).isNotEmpty(), bad)
        val picker = "rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments())"
        assertEquals(emptyList<String>(), scan("ui/RipFilesScreen.kt", picker))
        for (other in listOf("ui/SshKeyScreen.kt", "ui/TerminalScreen.kt", "ui/BackupScreen.kt", "ui/SessionLogControls.kt", "ui/AboutScreen.kt", here)) assertTrue(scan(other, picker).isNotEmpty(), other)
        for (bad in listOf("OpenDocumentTree", "CreateDocument", "GetContent", "OpenDocument")) {
            assertTrue(scan("ui/RipFilesScreen.kt", "ActivityResultContracts.$bad()").isNotEmpty(), bad)
        }
    }

    @Test
    fun manifestRequestsInternetAndOneSessionServiceAndExportsOnlyTheLauncherActivity() {
        val m = File(repoRoot(), "app/src/main/AndroidManifest.xml").readText()
        val perms = Regex("""<uses-permission\s+android:name="([^"]+)"""").findAll(m).map { it.groupValues[1] }.toList()
        assertEquals(listOf("INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE").map { "android.permission.$it" }, perms)
        val actions = Regex("""<action\s+android:name="([^"]+)"""").findAll(m).map { it.groupValues[1] }.toList()
        assertEquals(listOf("android.intent.action.MAIN"), actions, "no deep-link or VIEW/SEND intent filter may be added")
        assertEquals(1, Regex("""android:exported="true"""").findAll(m).count())
        // 0.9.1 (#20): a provider block that only removes library entries from the merged manifest declares nothing.
        val declared = removalOnlyProvider.replace(m, "")
        assertTrue(!declared.contains("<provider") && !declared.contains("<receiver") && declared.split("<service").size == 2)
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
