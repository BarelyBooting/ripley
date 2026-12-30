package com.barelybooting.rip.data

import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SavedBbsTest {
    private fun bbs(id: String, name: String = "", fav: Boolean = false, last: Long = 0L, host: String = "$id.example.org") =
        SavedBbs(id, name, host, 22, true, GraphicsMode.RIP_154, sshUser = "u", favourite = fav, lastConnectedMs = last)

    @Test
    fun codec_roundTripsEveryField_includingAwkwardText() {
        val list = listOf(
            SavedBbs("a", "Name\twith\ttabs %25 and\nnewline", "bbs.example.org", 2222, true, GraphicsMode.RIP_20,
                "user%x", "Handle\r", true, 1234567890123L),
            SavedBbs("b", "", "10.0.0.1", 23, false, GraphicsMode.ANSI_ONLY),
        )
        assertEquals(list, SavedBbsCodec.decode(SavedBbsCodec.encode(list)))
    }

    @Test
    fun codec_skipsAMalformedLine_butKeepsTheRest() {
        val good = SavedBbsCodec.encode(listOf(bbs("a"), bbs("b")))
        val lines = good.split('\n').toMutableList()
        lines.add(2, "garbage\tline")
        val decoded = SavedBbsCodec.decode(lines.joinToString("\n"))
        assertEquals(listOf("a", "b"), decoded.map { it.id })
    }

    @Test
    fun codec_unknownHeaderOrEmpty_isEmpty() {
        assertEquals(emptyList<SavedBbs>(), SavedBbsCodec.decode(null))
        assertEquals(emptyList<SavedBbs>(), SavedBbsCodec.decode(""))
        assertEquals(emptyList<SavedBbs>(), SavedBbsCodec.decode("ripley-profiles 99\nx"))
    }

    /** #11: the exact line 0.9.1 writes, with ten fields. It loads, with key login off. */
    @Test
    fun codec_reads091Lists_withKeyLoginOff() {
        val old = "ripley-profiles 2\na\tBoard\tbbs.example.org\t2222\tssh\tRIP_20\tuser\tHandle\t1\t42\n"
        assertEquals(
            listOf(SavedBbs("a", "Board", "bbs.example.org", 2222, true, GraphicsMode.RIP_20, "user", "Handle", true, 42L)),
            SavedBbsCodec.decode(old),
        )
        assertFalse(SavedBbsCodec.decode(old).single().appIdentity)
        // The first ten fields are still written as 0.9.1 reads them, so going back to it keeps the list.
        assertTrue(SavedBbsCodec.encode(SavedBbsCodec.decode(old)).startsWith(old.trimEnd('\n') + "\t"))
    }

    @Test
    fun keyLogin_isKeptForSsh_andNeverForTelnet() {
        val b = bbs("a").copy(appIdentity = true)
        assertEquals(listOf(b), SavedBbsCodec.decode(SavedBbsCodec.encode(listOf(b))))
        assertTrue(b.toProfile().appIdentity)
        val telnet = b.copy(ssh = false)
        assertFalse(telnet.toProfile().appIdentity)
        assertFalse(SavedBbsCodec.decode(SavedBbsCodec.encode(listOf(telnet))).single().appIdentity)
        val forged = SavedBbsCodec.encode(listOf(b)).replace("\tssh\t", "\ttelnet\t")
        assertFalse(SavedBbsCodec.decode(forged).single().appIdentity)
    }

    /** The last connection is kept by position, the list and the backup by name: neither may change for an older record. */
    @Test
    fun graphicsModes_keepTheirPlacesAndNames() {
        assertEquals(listOf("RIP_154", "RIP_20", "ANSI_ONLY", "RIP_20X", "SIXEL"), GraphicsMode.entries.map { it.name })
        assertEquals(listOf("RIPSCRIP015410", "RIPSCRIP020000", "", "RIPSCRIP020091", ""), GraphicsMode.entries.map { it.probe })
        assertEquals(GraphicsMode.entries.toSet(), GraphicsMode.choices.toSet())
        for (g in GraphicsMode.entries) {
            val b = bbs("a").copy(graphics = g)
            assertEquals(listOf(b), SavedBbsCodec.decode(SavedBbsCodec.encode(listOf(b))))
        }
    }

    @Test
    fun codec_unknownGraphicsName_fallsBackToTheDefault() {
        val text = SavedBbsCodec.encode(listOf(bbs("a"))).replace("RIP_154", "RIP_99")
        assertEquals(GraphicsMode.RIP_154, SavedBbsCodec.decode(text).single().graphics)
    }

    @Test
    fun sections_pinFavourites_thenRecentNewestFirst_thenTheRestByName() {
        val list = listOf(
            bbs("1", "zeta"), bbs("2", "Alpha"), bbs("3", "old", last = 10), bbs("4", "new", last = 20),
            bbs("5", "Fav B", fav = true, last = 99), bbs("6", "fav a", fav = true),
        )
        val s = SavedBbsList.sections(list)
        assertEquals(listOf(BbsSection.FAVOURITES, BbsSection.RECENT, BbsSection.SAVED), s.map { it.first })
        assertEquals(listOf("6", "5"), s[0].second.map { it.id })
        assertEquals(listOf("4", "3"), s[1].second.map { it.id })
        assertEquals(listOf("2", "1"), s[2].second.map { it.id })
        assertTrue(SavedBbsList.sections(emptyList()).isEmpty())
    }

    @Test
    fun upsertDeleteFavouriteAndMarkConnected() {
        var list = SavedBbsList.upsert(emptyList(), bbs("a"))
        list = SavedBbsList.upsert(list, bbs("a", "renamed"))
        assertEquals(listOf("renamed"), list.map { it.name })
        list = SavedBbsList.toggleFavourite(list, "a")
        assertTrue(list.single().favourite)
        list = SavedBbsList.markConnected(list, "a", 42)
        assertEquals(42, list.single().lastConnectedMs)
        assertEquals(emptyList<SavedBbs>(), SavedBbsList.delete(list, "a"))
    }

    @Test
    fun resolveNew_reusesTheSameEndpoint_keepingNameAndFavourite() {
        val saved = bbs("a", "My board", fav = true, last = 5)
        val fresh = bbs("new").copy(host = saved.host.uppercase())
        val r = SavedBbsList.resolveNew(listOf(saved), fresh)
        assertEquals("a", r.id)
        assertEquals("My board", r.name)
        assertTrue(r.favourite)
        // A different SSH user is a different login, so a new entry.
        assertEquals("x", SavedBbsList.resolveNew(listOf(saved), bbs("x", host = saved.host).copy(sshUser = "v")).id)
    }

    @Test
    fun toProfile_carriesNoUserForTelnet_andDisplayNameFallsBackToHost() {
        val t = SavedBbs("t", "", "bbs.example.org", 2323, false, GraphicsMode.RIP_154, sshUser = "leftover")
        assertEquals(Profile("bbs.example.org", "2323", "", false, GraphicsMode.RIP_154), t.toProfile())
        assertEquals("bbs.example.org:2323", t.displayName)
        assertEquals("bbs.example.org", t.copy(port = 23).displayName)
    }

    /** Profile export path: the saved record has no field that could hold a secret. */
    @Test
    fun savedBbs_hasNoSecretField() {
        val names = SavedBbs::class.java.declaredFields.map { it.name.lowercase() }
        assertTrue(names.contains("host"), "population check: reflection found $names")
        for (bad in listOf("pass", "secret", "key", "token", "credential", "pin")) {
            assertFalse(names.any { bad in it && it != "favourite" }, "field like '$bad' in $names")
        }
    }
}
