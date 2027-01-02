package com.barelybooting.rip.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.barelybooting.rip.ui.BbsListText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The BBS list: every format with invented boards, hostile files, merging, searching, storing and adding. */
class BbsListTest {
    private val dashes = "-".repeat(74)

    private fun entry(
        name: String, telnet: String, ssh: String = "", location: String = "Springfield, OR, USA", software: String = "Mystic", nodes: String = "4", text: String = "",
    ) = "\r\n   $name\r\n   Last Updated: March 2, 2026 \r\n\r\n   Telnet: $telnet\r\n      SSH: $ssh\r\n      WEB: example.org\r\n    Email: \r\n" +
        " Location: $location\r\n  Dial-Up: \r\n Software: ${software.padEnd(20)}Total Nodes: ${nodes.padEnd(6)}Login: NEW\r\n\r\n$text\r\n"

    private fun long(vararg entries: String) =
        "   An invented list\r\n Telnet: list.example.org:24\r\n" + entries.joinToString("") { "$dashes\r\n$it" } + "$dashes\r\nTOTAL SYSTEMS LISTED: ${entries.size}\r\n"

    private val header = "bbsName, bbsSysop, newLogin, TelnetAddress, bbsPort, sshPort, WebAddress, location, Modem, software\n"

    private fun read(bytes: ByteArray) = (BbsListFile.read(bytes) as? BbsListFile.Result.Read)?.content
    private fun read(text: String) = read(text.toByteArray())!!

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    // ---- formats ----

    @Test
    fun theLongText_givesFieldsAndDescription_andNotItsOwnIntroduction() {
        val c = read(
            long(
                entry("* FIRST BOARD", "one.example.org:6523", "guest@ssh.example.org:2222", software = "MajorBBS, Worldgroup", text = "Games &amp; files.&nbsp;\r\n\r\n\r\n\r\nSecond part"),
                entry("SECOND BOARD", "two.example.org", ":8074", nodes = ""),
                entry("THIRD BOARD", "", "three.example.org"),
            ),
        )
        assertEquals(0, c.skipped)
        assertEquals(
            ListedBbs(
                "FIRST BOARD", "one.example.org", 6523, "ssh.example.org", 2222, "guest", "Springfield, OR, USA", "MajorBBS, Worldgroup", "4", "March 2, 2026",
                "Games & files.\n\nSecond part",
            ),
            c.boards[0],
        )
        assertEquals(listOf("two.example.org", 23, "two.example.org", 8074, ""), c.boards[1].run { listOf(host, port, sshHost, sshPort, nodes) })
        assertEquals(listOf("three.example.org", 0, "three.example.org", 22), c.boards[2].run { listOf(host, port, sshHost, sshPort) })
    }

    @Test
    fun aDescription_joinsOnlyTheLinesThatWereFull() {
        val full = "word ".repeat(14) + "end" // 73 letters
        assertEquals("$full then more\nShort\nlines", read(long(entry("A", "a.example.org", text = "$full\r\nthen more\r\nShort\r\nlines"))).boards[0].description)
    }

    @Test
    fun theTable_isReadByItsHeader_withQuotesAndGaps() {
        val c = read(
            header + "One,Op,NEW,one.example.org,6523,,,\"Springfield, OR, USA\",,\"Mystic\"\n" +
                "\"The \"\"Two\"\"\",,,two.example.org,,22,,\"Oslo, , Norway\",,\"Synchronet\"\n" +
                "Bad port,,,bad.example.org,99999,,,,,\n" + "No address,,,,23,,,,,\n" + "Open quote,,,\"x.example.org,23,,,,,\n" +
                "Stray comma,,,y.example.org,23,,,Oslo, , Norway,,Mystic\n",
        )
        assertEquals(listOf("One", "The \"Two\""), c.boards.map { it.name })
        assertEquals(listOf(6523, 0), c.boards[0].run { listOf(port, sshPort) })
        assertEquals(listOf(23, "two.example.org", 22), c.boards[1].run { listOf(port, sshHost, sshPort) })
        assertEquals(4, c.skipped)
    }

    @Test
    fun thePhoneBook_isRead_andItsPasswordsAreNot() {
        val c = read(
            "; my boards\n[One]\n\tAddress        =one.example.org\n\tPort           =2323\n\tConnectionType =Telnet\n\tPassword       =hunter2\n\tUserName=me\n" +
                "[Two]\nAddress=two.example.org\nConnectionType=SSH\nUserName=guest\nPassword=hunter2\nSystemPassword=hunter2\n" +
                "[Three]\nAddress=three.example.org\nConnectionType=RLogin\n[Four]\nPort=23\n[Not said]\nAddress=four.example.org\nPort=2222\n",
        )
        assertEquals(listOf("One", "Two"), c.boards.map { it.name })
        assertEquals(listOf("one.example.org", 2323, ""), c.boards[0].run { listOf(host, port, sshUser) })
        assertEquals(listOf(0, "two.example.org", 22, "guest"), c.boards[1].run { listOf(port, sshHost, sshPort, sshUser) })
        assertEquals(3, c.skipped)
        assertFalse("hunter2" in c.boards.toString())
        val inAddress = read(long(entry("A", "a.example.org", "bbs:hunter2@a.example.org"))).boards.single()
        assertEquals("bbs", inAddress.sshUser)
        assertFalse("hunter2" in inAddress.toString())
    }

    @Test
    fun theEncoding_isWorkedOutFromTheBytes() {
        fun city(bytes: ByteArray) = read(bytes)!!.boards.single().location
        val text = long(entry("A", "a.example.org", location = "Malm\u00F6, , Sweden"))
        for (b in listOf(text.toByteArray(), "\uFEFF$text".toByteArray(), text.toByteArray(Charsets.ISO_8859_1))) assertEquals("Malm\u00F6, , Sweden", city(b))
        val dos = text.toByteArray(Charsets.ISO_8859_1).map { if (it == 0xF6.toByte()) 0x94.toByte() else it }.toByteArray()
        assertEquals("Malm\u00F6, , Sweden", city(dos))
    }

    // ---- ZIP and merge ----

    @Test
    fun aZip_prefersTheLongText_andTheTableFillsTheGaps() {
        val text = long(entry("ONE BOARD", "one.example.org:23", software = "", text = "Hello"), entry("OLD NAME", "two.example.org"), entry("OTHER NAME", "two.example.org"))
        val csv = header + "One Board,,,ONE.example.org,,2222,,\"Oslo, , Norway\",,\"Mystic\"\nOther Name,,,two.example.org,,,,,,\nNew,,,new.example.org,,,,,,\n"
        for (files in listOf(listOf("b.csv" to csv, "dir/a.txt" to text), listOf("a.txt" to text, "b.csv" to csv))) {
            val c = read(zip("readme.txt" to "Nothing here".toByteArray(), *files.map { it.first to it.second.toByteArray() }.toTypedArray()))!!
            assertEquals(listOf("One Board", "OLD NAME", "Other Name", "New"), c.boards.map { it.name })
            val one = c.boards[0]
            assertEquals(listOf("Springfield, OR, USA", "Mystic", "Hello", 2222), listOf(one.location, one.software, one.description, one.sshPort))
        }
    }

    @Test
    fun aPhoneBookInAZip_countsOnlyUnderItsOwnName() {
        val book = "[One]\nAddress=one.example.org\nPort=22\nConnectionType=SSH\n".toByteArray()
        val text = "a.txt" to long(entry("A", "a.example.org")).toByteArray()
        assertEquals(listOf("A", "One"), read(zip("syncterm.lst" to book, text))!!.boards.map { it.name })
        assertEquals(listOf("A"), read(zip("other.txt" to book, text))!!.boards.map { it.name })
    }

    @Test
    fun aHostileZip_isRefusedOrHarmless() {
        val list = long(entry("A", "a.example.org")).toByteArray()
        val bomb = ByteArray(BbsListFile.MAX_UNPACKED + 1) { ' '.code.toByte() }
        // Also in a file RIPley has no use for, which still has to be unpacked to get past it.
        for (name in listOf("big.txt", "big.exe")) assertEquals(BbsListFile.Result.TooLarge, BbsListFile.read(zip("a.txt" to list, name to bomb)))
        val many = Array(BbsListFile.MAX_ZIP_FILES + 1) { "$it.txt" to ByteArray(0) }
        assertEquals(BbsListFile.Result.TooLarge, BbsListFile.read(zip(*many)))
        assertEquals(1, read(zip("../../etc/a.txt" to list, "C:\\x.exe" to list, "inner.zip" to zip("b.txt" to long(entry("B", "b.example.org")).toByteArray())))!!.boards.size)
        assertEquals(BbsListFile.Result.NotAList, BbsListFile.read(zip("inner.zip" to zip("a.txt" to list))))
        val whole = zip("a.txt" to list)
        for (cut in whole.indices step 7) BbsListFile.read(whole.copyOf(cut)) // no exception, whatever it makes of it
        for (i in whole.indices) BbsListFile.read(whole.copyOf().also { it[i] = (it[i].toInt() xor 0x55).toByte() })
    }

    // ---- hostile text ----

    @Test
    fun everyField_isBoundedAndCleaned() {
        val long = "x".repeat(50_000)
        val b = read(long(entry("N\u001B[31m\u202E\u0000$long", "a.example.org", location = long, software = "S$long", text = "\u001B]0;t\u0007T\u202E\t!\r\n" + "$long\r\n".repeat(20)))).boards.single()
        assertTrue(b.name.startsWith("N[31mxxx") && b.name.length == ListedBbs.MAX_FIELD)
        assertTrue(b.location.length <= ListedBbs.MAX_FIELD && b.software.length <= ListedBbs.MAX_FIELD)
        assertTrue(b.description.startsWith("]0;tT ! xxx") && b.description.length <= ListedBbs.MAX_DESCRIPTION)
        assertTrue(SafeText.isSafe(b.description.replace("\n", ""), ListedBbs.MAX_DESCRIPTION))
        assertTrue(SafeText.isSafe(b.toSaved(false, "i").name, BoardBackup.MAX_NAME))
    }

    @Test
    fun aBadAddress_isSkippedAndCounted() {
        val bad = listOf("a.example.org:0", "a.example.org:65536", "a.example.org:x", "a.example.org:", "a.example.org:+23", "a.example.org:99999999999", "a b.example.org",
            "a/b", "-a.example.org", "\u0430.example.org", "a".repeat(300), "a:23:24", "a.example.org\u202E", "")
        val c = read(long(entry("GOOD", "good.example.org"), *bad.map { entry("BAD", it) }.toTypedArray()))
        assertEquals(listOf("GOOD"), c.boards.map { it.name })
        assertEquals(bad.size, c.skipped)
        // A bad SSH address costs only the SSH address.
        assertEquals(0, read(long(entry("A", "a.example.org", "a.example.org:0"))).boards.single().sshPort)
    }

    @Test
    fun noList_tooLarge_andTooManyAreSaid() {
        for (none in listOf("", "Hello", "a,b,c\n1,2,3", "[x]\ny=z", long(), "Software: none")) assertEquals(BbsListFile.Result.NotAList, BbsListFile.read(none.toByteArray()), none)
        assertEquals(BbsListFile.Result.NotAList, BbsListFile.read(ByteArray(5000) { (it * 31).toByte() }))
        assertEquals(BbsListFile.Result.TooLarge, BbsListFile.read(ByteArray(BbsListFile.MAX_BYTES + 1)))
        val c = read(header + (0..BbsListFile.MAX_BOARDS).joinToString("") { "B$it,,,b$it.example.org,,,,,,\n" })
        assertEquals(BbsListFile.MAX_BOARDS, c.boards.size)
        assertEquals(1, c.skipped)
    }

    // ---- search ----

    private fun board(name: String, location: String = "", software: String = "", description: String = "", ssh: Int = 0) =
        ListedBbs(name, name.filter { it.isLetterOrDigit() }.lowercase() + ".example.org", 23, if (ssh > 0) "s.example.org" else "", ssh, "", location, software, "", "", description)

    private val index = BbsListIndex(
        BbsList(
            "f.txt", 0, 0,
            listOf(
                board("Zulu", "Portland, OR, USA", "Mystic", "TradeWars 2002 and L.O.R.D."),
                board("alpha", "Salem, OR, United States", "mystic", "We praise the lord. FidoNet, files", ssh = 22),
                board("Malm\u00F6 BBS", "Malm\u00F6, , Sweden", "Synchronet", "LORD and RIP graphics on an Amiga"),
                board("Rip City", "Internet", "Mystic", "PETSCII for your C64"),
                board("Trade", ", WA, US", "TWGS"),
            ),
        ),
    )

    private fun names(f: BbsListFilter) = index.find(f).map { it.name }

    @Test
    fun theSearch_wantsEveryWord_inAnyField_withoutCaseOrAccents() {
        assertEquals(listOf("alpha", "Malm\u00F6 BBS", "Rip City", "Trade", "Zulu"), names(BbsListFilter()))
        assertEquals(listOf("Malm\u00F6 BBS"), names(BbsListFilter("malmo SYNCHRONET")))
        assertEquals(listOf("alpha"), names(BbsListFilter("  fidonet mystic ")))
        assertEquals(emptyList<String>(), names(BbsListFilter("zulu sweden")))
    }

    @Test
    fun theFilters_offerWhatTheListHas_andCombine() {
        assertEquals(listOf("usa" to 3, "sweden" to 1), index.countries.map { it.key to it.count })
        assertEquals("USA", index.countries[0].label)
        assertEquals(listOf("OR" to 2, "WA" to 1), index.regions("usa").map { it.label to it.count })
        assertEquals(emptyList<Any>(), index.regions("sweden") + index.regions(null))
        assertEquals(BbsListIndex.Choice("mystic", "Mystic", 3), index.software[0])
        assertEquals(listOf("alpha", "Zulu"), names(BbsListFilter(country = "usa", region = "or")))
        assertEquals(listOf("alpha", "Rip City", "Zulu"), names(BbsListFilter(software = "mystic")))
        assertEquals(listOf("alpha"), names(BbsListFilter(ssh = true, software = "mystic")))
    }

    @Test
    fun theTopics_arePlainWords() {
        fun topic(vararg t: BbsTopic) = names(BbsListFilter(topics = t.toSet()))
        assertEquals(listOf("Trade", "Zulu"), topic(BbsTopic.TRADEWARS))
        assertEquals(listOf("Malm\u00F6 BBS"), topic(BbsTopic.LORD))
        assertEquals(listOf("Malm\u00F6 BBS"), topic(BbsTopic.RIP), "a name with the word is not about RIP")
        assertEquals(listOf("alpha"), topic(BbsTopic.FILES, BbsTopic.NETWORKS))
        assertEquals(listOf("Rip City"), topic(BbsTopic.COMMODORE))
        assertEquals(emptyList<String>(), topic(BbsTopic.ATARI) + topic(BbsTopic.AMIGA, BbsTopic.FILES))
    }

    @Test
    fun theSearch_looksAtTheAddressToo() {
        assertEquals(listOf("Rip City"), names(BbsListFilter("ripcity.example")))
        assertEquals(listOf("alpha"), names(BbsListFilter("s.example.org mystic")))
    }

    // ---- sort ----

    private fun sorted(boards: List<ListedBbs>, by: BbsSort, reversed: Boolean = false, f: BbsListFilter = BbsListFilter()) =
        BbsListIndex(BbsList("f.txt", 0, 0, boards)).find(f, BbsListOrder(by, reversed)).joinToString("") { it.name }

    @Test
    fun theSort_goesBothWays_andWhatIsMissingStaysLast() {
        val boards = listOf(
            board("E"), board("d", "Salem, OR, USA", "mystic").copy(nodes = "10", updated = "March 2, 2026"),
            board("C", "Oslo, , Norway", "Synchronet").copy(nodes = "9", updated = "December 31, 2025"),
            board("B", "Austin, TX, United States", "Mystic").copy(nodes = "9", updated = "3/4/2026"),
            board("A", software = "\u00C9lan").copy(nodes = "about 4", updated = "February 30, 2026"),
        )
        assertEquals("ABCdE", sorted(boards, BbsSort.NAME))
        assertEquals("EdCBA", sorted(boards, BbsSort.NAME, true))
        assertEquals("CdBAE", sorted(boards, BbsSort.LOCATION), "country, region, city")
        assertEquals("BdCAE", sorted(boards, BbsSort.LOCATION, true))
        assertEquals("ABdCE", sorted(boards, BbsSort.SOFTWARE))
        assertEquals("CBdAE", sorted(boards, BbsSort.SOFTWARE, true))
        assertEquals("dBCAE", sorted(boards, BbsSort.NODES))
        assertEquals("BCdAE", sorted(boards, BbsSort.NODES, true))
        assertEquals("dCABE", sorted(boards, BbsSort.UPDATED))
        assertEquals("CdABE", sorted(boards, BbsSort.UPDATED, true))
        assertEquals("Bd", sorted(boards, BbsSort.NODES, true, BbsListFilter("mystic", country = "usa")))
    }

    @Test
    fun numbersAndDates_areReadOnlyWhenClear() {
        fun first(a: ListedBbs, by: BbsSort) = sorted(listOf(board("A"), a), by) != "A" + a.name
        for (s in listOf("4", " 12 ", "0")) assertTrue(first(board("Z").copy(nodes = s), BbsSort.NODES), s)
        for (s in listOf("", "4+", "-4", "2 or 3", "many", "99999999999", "\u0664")) assertFalse(first(board("Z").copy(nodes = s), BbsSort.NODES), s)
        for (s in listOf("March 2, 2026", "mar 2, 2026", "2 March 2026", "2026-03-02")) assertTrue(first(board("Z").copy(updated = s), BbsSort.UPDATED), s)
        for (s in listOf("", "2026", "March 2026", "03/25/2026", "2026-13-01", "last week", "March 2, 26")) assertFalse(first(board("Z").copy(updated = s), BbsSort.UPDATED), s)
    }

    @Test
    fun onlyWhatTheListHas_isOffered() {
        val bare = BbsListIndex(BbsList("f.csv", 0, 0, listOf(board("A"), board("B"))))
        assertEquals(listOf(BbsSort.NAME), bare.sorts)
        assertEquals(listOf(false, false, 0, 0, 0), bare.run { listOf(offersTelnet, offersSsh, topics.size, software.size, countries.size) })
        assertEquals(listOf(BbsSort.NAME, BbsSort.LOCATION, BbsSort.SOFTWARE), index.sorts)
        assertEquals(listOf(false, true), listOf(index.offersTelnet, index.offersSsh))
        assertEquals(BbsTopic.entries - BbsTopic.ATARI - BbsTopic.GAMES, index.topics)
        val mixed = BbsListIndex(BbsList("f.csv", 0, 0, listOf(board("A"), board("B", ssh = 22), board("C", ssh = 22).copy(port = 0), board("D").copy(nodes = "2"))))
        assertEquals(listOf(true, true), listOf(mixed.offersTelnet, mixed.offersSsh))
        assertEquals(listOf(BbsSort.NAME, BbsSort.NODES), mixed.sorts)
        fun found(f: BbsListFilter) = mixed.find(f).joinToString("") { it.name }
        assertEquals(listOf("ABD", "BC", "B"), listOf(found(BbsListFilter(telnet = true)), found(BbsListFilter(ssh = true)), found(BbsListFilter(telnet = true, ssh = true))))
    }

    // ---- store and add ----

    private class MemoryStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    }

    @Test
    fun theStore_keepsOneList_andForgetsIt() = runBlocking {
        val store = BbsListStore(MemoryStore())
        assertNull(store.list.first())
        store.replace(BbsList("old.txt", 1, 0, listOf(board("Old"))))
        val boards = listOf(board("Tab\tand%", description = "Two\nlines"), board("B", ssh = 2222))
        store.replace(BbsList("new.zip", 5, 3, boards))
        val l = store.list.first()!!
        assertEquals(listOf("new.zip", 5L, 3, boards), listOf(l.file, l.openedMs, l.skipped, l.boards))
        store.remove()
        assertNull(store.list.first())
        assertNull(BbsListCodec.decode("other\nx\t1\t2\n"))
        assertNotNull(BbsListCodec.decode("ripley-bbs-list 1\nx\t1\t2\ndamaged\n"))
    }

    @Test
    fun adding_savesOnce_perHostPortAndProtocol() {
        val b = ListedBbs("N".repeat(100), "a.example.org", 2323, "s.example.org", 2222, "guest")
        val telnet = b.toSaved(ssh = false, id = "1")
        assertEquals(listOf("1", 60, "a.example.org", 2323, false, "", 0L), telnet.run { listOf(id, name.length, host, port, ssh, sshUser, lastConnectedMs) })
        assertTrue(telnet.asksAboutTelnet)
        val ssh = b.toSaved(ssh = true, id = "2")
        assertEquals(listOf("s.example.org", 2222, true, "guest", false), ssh.run { listOf(host, port, this.ssh, sshUser, appIdentity) })
        val once = SavedBbsList.add(SavedBbsList.add(emptyList(), telnet), ssh)
        assertEquals(listOf("1", "2"), once.map { it.id })
        assertEquals(once, SavedBbsList.add(once, telnet.copy(id = "3", name = "Other", host = "A.example.org")))
    }

    @Test
    fun theStar_addsPinnedOnce_andUnpinsWithoutDeleting() {
        val b = ListedBbs("A", "a.example.org", 23, "a.example.org", 22, "guest")
        fun tap(list: List<SavedBbs>, l: ListedBbs = b) = SavedBbsList.toggleFavourite(list, l.lines("new"))
        val added = tap(emptyList())
        assertEquals(listOf(b.toSaved(false, "new").copy(favourite = true)), added)
        assertEquals(0L, added.single().lastConnectedMs)
        val off = tap(added)
        assertEquals(added.map { it.copy(favourite = false) }, off)
        assertEquals(added, tap(off), "no second copy")
        // Saved over SSH only, by another name and user: that one is pinned.
        val mine = b.toSaved(true, "mine").copy(name = "Mine", host = "A.example.org", sshUser = "me")
        val other = SavedBbs("o", "", "a.example.org", 2323, false, mine.graphics, favourite = true)
        assertEquals(listOf(other, mine.copy(favourite = true)), tap(listOf(other, mine)))
        // Pinned over both: one tap unpins the board.
        assertEquals(listOf(other, mine, off.single()), tap(listOf(other, mine.copy(favourite = true), added.single())))
    }

    @Test
    fun theStar_doesNotAddSshWithoutAUsername_butPinsItWhenSaved() {
        val b = ListedBbs("A", "a.example.org", 0, "a.example.org", 22)
        assertFalse(SavedBbsList.canAdd(b.lines("new").single()))
        assertEquals(emptyList<SavedBbs>(), SavedBbsList.toggleFavourite(emptyList(), b.lines("new")))
        val saved = b.toSaved(true, "1").copy(sshUser = "me")
        assertEquals(listOf(saved.copy(favourite = true)), SavedBbsList.toggleFavourite(listOf(saved), b.lines("new")))
    }

    @Test
    fun theWords_countAndExplain() {
        val sortedBy = ListedBbs("A", "a.example.org", 23, location = "Oslo, , Norway", nodes = "4", updated = "March 2, 2026")
        assertEquals("4 nodes · Oslo, Norway", BbsListText.line(sortedBy, BbsSort.NODES))
        assertEquals("1 node · Oslo, Norway", BbsListText.line(sortedBy.copy(nodes = "1"), BbsSort.NODES))
        assertEquals("March 2, 2026 · Oslo, Norway", BbsListText.line(sortedBy, BbsSort.UPDATED))
        assertEquals("1 board", BbsListText.count(1, 1))
        assertEquals("3 of 20 boards", BbsListText.count(3, 20))
        assertEquals("Oslo, Norway · Mystic", BbsListText.line(ListedBbs("A", "a.example.org", 23, location = "Oslo, , Norway", software = "Mystic")))
        assertEquals("f.txt, opened today.", BbsListText.about(BbsList("f.txt", 0, 0, emptyList()), "today"))
        assertEquals("f.txt, opened today. 2 entries could not be used.", BbsListText.about(BbsList("f.txt", 0, 2, emptyList()), "today"))
        for (kind in listOf(".zip", ".txt", ".csv", ".lst")) assertTrue(kind in BbsListText.EMPTY)
    }
}
