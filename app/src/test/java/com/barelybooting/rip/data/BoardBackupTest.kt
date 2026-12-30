package com.barelybooting.rip.data

import com.barelybooting.rip.session.Charset
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.TermSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.random.Random

class BoardBackupTest {
    private val ssh = SavedBbs(
        "id-1", "Tab\there \uD83D\uDE80 50%", "bbs.example.org", 2222, true, GraphicsMode.RIP_20, "guest", "Handle", true, 1234567L,
        appIdentity = true, size = TermSize.S132X50, charset = Charset.UTF_8,
    )
    private val telnet = SavedBbs("id-2", "", "old.example", 23, false, GraphicsMode.ANSI_ONLY, sshUser = "leftover")
    private val quick = listOf(
        QuickText("q1", "", "guest", true, null), QuickText("q2", "Menu", "x%y", false, "id-1"), QuickText("q3", "Lost", "z", true, "gone"),
    )
    private val settings = AppSettings(sound = false, theme = AppTheme.AMBER, font = TerminalFont.CLASSIC)
    private var n = 0
    private val newId = { "new-${n++}" }

    private fun file(boards: List<SavedBbs> = listOf(ssh, telnet), q: List<QuickText> = quick, s: AppSettings = settings) =
        BoardBackup.export(boards, q, s).text
    private fun read(s: String) = BoardBackup.read(s.toByteArray())

    // ---- content ----

    @Test
    fun roundTrip_ontoAnEmptyPhone() {
        val e = BoardBackup.export(listOf(ssh, telnet), quick, settings)
        assertEquals(listOf(2, 2, 1), listOf(e.boards, e.quickTexts, e.leftOut)) // q3 belongs to no board
        val c = read(e.text)!!
        assertEquals(settings, c.settings)
        val p = BoardBackup.plan(emptyList(), c, newId)!!
        // Not in the file: the last connect and the choice to use the SSH key. The tab in the name is not allowed.
        assertEquals(
            listOf(ssh.copy(id = "new-0", name = "Tabhere \uD83D\uDE80 50%", appIdentity = false, lastConnectedMs = 0), telnet.copy(id = "new-1", sshUser = "")),
            p.boards,
        )
        assertEquals(p.boards, p.added)
        val q = BoardBackup.planQuick(emptyList(), c, p.ids, newId)
        assertEquals(listOf("guest" to null, "x%y" to "new-0"), q.texts.map { it.text to it.boardId })
    }

    @Test
    fun theFile_hasNoSecretsAndSaysSoInItsMaking() {
        val text = file()
        for (bad in listOf("1234567", "id-1", "leftover", "PRIVATE KEY", "ssh-ed25519", "SHA256:")) assertFalse(bad in text, bad)
        // The code that makes, reads and stores backups never touches the stores that hold keys, nor a password.
        val main = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/barelybooting/rip") }.first { it.isDirectory }
        fun secretStores(code: String) = listOf("SshKeyVault", "KnownHosts", "known_hosts", "TrustedKeys", "LoginKey", "SafetyStore", "password:").filter { it in code }
        for (f in listOf("data/BoardBackup.kt", "session/BackupViewModel.kt")) assertEquals(emptyList<String>(), secretStores(File(main, f).readText()), f)
        assertEquals(listOf("SshKeyVault"), secretStores("val v = SshKeyVault(app)"))
        assertEquals(setOf("sound", "theme", "font", "speed", "dialSound", "rotateHintShown"), AppSettings::class.java.declaredFields.map { it.name }.filterNot { '$' in it }.toSet())
    }

    /** Whatever the list holds, the app can read the file it wrote. */
    @Test
    fun whatIsExported_canBeImported() {
        val odd = listOf(
            ssh.copy(id = "a", name = "x".repeat(300)), ssh.copy(id = "b", host = "has space"), ssh.copy(id = "c", sshUser = "u".repeat(101)),
            ssh.copy(id = "d", name = "bidi\u202eevil", bbsHandle = "h\u0000"), ssh.copy(id = "e", port = 0), telnet, telnet.copy(id = "f"),
        )
        val e = BoardBackup.export(odd, emptyList(), settings)
        assertEquals(4, e.boards)
        assertEquals(3, e.leftOut)
        assertEquals(4, read(e.text)!!.boards.size)
        val many = List(BoardBackup.MAX_BOARDS + 3) { telnet.copy(id = "m$it", host = "h$it.example") }
        val m = BoardBackup.export(many, emptyList(), settings)
        assertEquals(3, m.leftOut)
        assertEquals(BoardBackup.MAX_BOARDS, read(m.text)!!.boards.size)
    }

    // ---- merging ----

    @Test
    fun importingYourOwnFile_changesNothing() {
        val twice = listOf(ssh.copy(name = "One"), ssh.copy(id = "id-3", name = "Two"), telnet)
        val q = quick.take(2)
        val p = BoardBackup.plan(twice, read(file(twice, q))!!, newId)!!
        assertEquals(twice, p.boards)
        assertEquals(listOf(0, 0, 3), listOf(p.added.size, p.updated.size, p.unchanged))
        assertEquals(q, BoardBackup.planQuick(q, read(file(twice, q))!!, p.ids, newId).texts)
    }

    @Test
    fun aMatch_isUpdated_andNothingIsEverRemoved() {
        val mine = listOf(ssh.copy(name = "Old name", appIdentity = true), SavedBbs("k", "Keep", "keep.example", 23, false, GraphicsMode.RIP_154))
        val p = BoardBackup.plan(mine, read(file(listOf(ssh.copy(name = "New name", host = "BBS.example.org", favourite = false))))!!, newId)!!
        assertEquals(listOf(ssh.copy(name = "New name", favourite = false), mine[1]), p.boards)
        assertEquals(listOf(mine[0] to p.boards[0]), p.updated)
        assertEquals(mine[1], BoardBackup.plan(mine, read(file(emptyList()))!!, newId)!!.boards[1])
    }

    /** The security mode: a file with the same board as Telnet adds a second board and points it out. */
    @Test
    fun anSshBoard_neverBecomesTelnet() {
        val mine = listOf(ssh)
        val evil = ssh.copy(ssh = false, sshUser = "", appIdentity = false)
        val p = BoardBackup.plan(mine, read(file(listOf(evil)))!!, newId)!!
        assertEquals(ssh, p.boards[0])
        assertEquals(1, p.added.size)
        assertFalse(p.added.single().ssh)
        assertEquals(p.added, p.telnetBesideSsh)
        assertTrue(p.updated.isEmpty())
        // The default Telnet port of the same host counts as well; another host does not.
        assertEquals(1, BoardBackup.plan(mine, read(file(listOf(evil.copy(port = 23, host = "BBS.EXAMPLE.ORG"))))!!, newId)!!.telnetBesideSsh.size)
        assertEquals(1, BoardBackup.plan(mine, read(file(listOf(evil.copy(port = 23, host = "bbs.example.org."))))!!, newId)!!.telnetBesideSsh.size)
        assertEquals(0, BoardBackup.plan(mine, read(file(listOf(telnet)))!!, newId)!!.telnetBesideSsh.size)
        // Another user on the same server is another login, so another board.
        assertEquals(1, BoardBackup.plan(mine, read(file(listOf(ssh.copy(sshUser = "root"))))!!, newId)!!.added.size)
        // A file cannot turn on key login, for a new board or an old one.
        val off = ssh.copy(appIdentity = false)
        assertFalse(BoardBackup.plan(listOf(off), read(file())!!, newId)!!.boards.any { it.appIdentity })
        assertNull(read(file().replace("\tssh\t", "\tssh+key\t")))
    }

    @Test
    fun theLimits_holdAcrossTheMerge() {
        val mine = List(BoardBackup.MAX_BOARDS) { telnet.copy(id = "m$it", host = "h$it.example", sshUser = "") }
        assertNull(BoardBackup.plan(mine, read(file(listOf(ssh)))!!, newId))
        assertNotNull(BoardBackup.plan(mine, read(file(mine.take(3)))!!, newId))
        val full = List(QuickTexts.MAX_PER_SCOPE) { QuickText("f$it", "", "f$it", true, null) }
        val c = read(file(emptyList(), quick.take(1)))!!
        val q = BoardBackup.planQuick(full, c, emptyMap(), newId)
        assertEquals(full, q.texts)
        assertEquals(1, q.noRoom)
    }

    // ---- hostile files ----

    @Test
    fun aFileWithAnythingOutOfPlace_isRefused() {
        val good = file()
        assertNotNull(read(good))
        val board = good.lines().first { it.startsWith("board\t1") }
        val bad = mapOf(
            "empty" to "", "header" to good.replace("backup 1", "backup 2"), "cut short" to good.dropLast(8), "no end" to good.substringBefore("end\t"),
            "after the end" to good + "board\n", "a second end" to good + good.lines().first { it.startsWith("end") } + "\n",
            "wrong count" to good.replace("end\t2", "end\t3"), "unknown record" to good.replace("quick\t", "run\t"),
            "bom" to "\uFEFF$good", "crlf" to good.replace("\n", "\r\n"), "port" to good.replace("\t2222\t", "\t70000\t"),
            "port sign" to good.replace("\t2222\t", "\t+222\t"), "port zero" to good.replace("\t2222\t", "\t0222\t"),
            "host" to good.replace("bbs.example.org", "bbs example"), "host path" to good.replace("bbs.example.org", "a/../b"),
            "host nul" to good.replace("bbs.example.org", "bbs%00.org"), "host newline" to good.replace("bbs.example.org", "bbs%0A.org"),
            "long host" to good.replace("bbs.example.org", "h".repeat(254)), "long name" to good.replace("50%25", "n".repeat(61)),
            "bidi" to good.replace("50%25", "\u202e"), "odd escape" to good.replace("50%25", "%41"), "bare percent" to good.replace("50%25", "%"),
            "protocol" to good.replace("\tssh\t", "\tSSH\t"), "graphics" to good.replace("RIP_20", "RIP_99"), "size" to good.replace("S132X50", "S999X999"),
            "flag" to good.replace("\t1\tS132X50", "\ttrue\tS132X50"), "no user" to good.replace("\tguest\tHandle", "\t\tHandle"),
            "extra field" to good.replace(board, "$board\tx"), "duplicate" to good.replace(board, "$board\n$board"),
            "number" to good.replace(board, board.replaceFirst("\t1\t", "\t7\t")), "setting twice" to good.replace("setting\tsound\t0", "setting\tsound\t0\nsetting\tsound\t1"),
            "unknown setting" to good.replace("setting\tsound", "setting\troot"), "missing setting" to good.replace("setting\tsound\t0\n", ""),
            "quick for no board" to good.replace("quick\t1\t", "quick\t9\t"), "empty quick" to good.replace("quick\t\t\tguest", "quick\t\t\t"),
            "quick control" to good.replace("quick\t\t\tguest", "quick\t\t\tgu%0Dest"), "long quick" to good.replace("quick\t\t\tguest", "quick\t\t\t" + "q".repeat(201)),
        )
        for ((what, text) in bad) {
            assertFalse(text == good, "$what changed nothing")
            assertNull(read(text), what)
        }
        assertNull(BoardBackup.read(good.toByteArray() + byteArrayOf(0xC3.toByte(), 10)))
        assertNull(BoardBackup.read(good.toByteArray(Charsets.UTF_16)))
    }

    @Test
    fun tooMuch_isRefused() {
        assertNull(BoardBackup.read(ByteArray(BoardBackup.MAX_BYTES + 1) { 10 }))
        fun boards(n: Int) = "ripley-backup 1\n" + file(emptyList(), emptyList()).lines().filter { it.startsWith("setting") }.joinToString("") { "$it\n" } +
            (1..n).joinToString("") { "board\t$it\t\th$it.example\t23\ttelnet\tRIP_154\t\t\t0\tS80X25\tCP437\n" } + "end\t$n\t0\n"
        assertEquals(500, read(boards(500))!!.boards.size)
        assertNull(read(boards(501)))
        fun texts(n: Int) = file(emptyList(), emptyList()).replace("end\t0\t0", (1..n).joinToString("") { "quick\t\t\tt$it\t1\n" } + "end\t0\t$n")
        assertEquals(20, read(texts(20))!!.quickTexts.size)
        assertNull(read(texts(21)))
    }

    /** Random damage never throws, and what still reads is within every limit. */
    @Test
    fun quickTextsOfAllBoardsTogether_areLimited() {
        fun many(boards: Int) = file(
            (1..boards).map { ssh.copy(id = "$it", host = "h$it.example.org") }, emptyList(),
        ).replace("end\t$boards\t0", (1..boards).joinToString("") { b -> (1..20).joinToString("") { "quick\t$b\t\tt$it\t1\n" } } + "end\t$boards\t${boards * 20}")
        assertEquals(500, read(many(25))!!.quickTexts.size)
        assertNull(read(many(26)))
    }

    @Test
    fun randomDamage_isRefusedOrHarmless() {
        val r = Random(7)
        val good = file().toByteArray()
        var refused = 0
        repeat(20_000) {
            val b = good.copyOf()
            repeat(r.nextInt(1, 4)) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }
            val c = BoardBackup.read(b)
            if (c == null) { refused++; return@repeat }
            for (x in c.boards) assertTrue(x.port in 1..65535 && SafeText.isSafe(x.host, 253) && SafeText.isSafe(x.name, 60) && !x.appIdentity)
            BoardBackup.plan(listOf(ssh), c, newId)
        }
        assertTrue(refused in 5_000..19_999, "refused $refused")
    }
}
