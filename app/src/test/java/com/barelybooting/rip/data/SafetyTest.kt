package com.barelybooting.rip.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * #22: the terms gate and the local block list. The rules are pure; the store tests use real DataStore files and
 * write each file at most once (a second rename over the same file fails on a Windows JVM host, see
 * ProfileMigrationTest).
 */
class SafetyTest {

    @TempDir
    lateinit var dir: File

    // The terms gate.

    @Test
    fun termsAreNeededUntilTheCurrentVersionIsAccepted() {
        assertTrue(Safety.termsNeeded(0), "never accepted")
        assertTrue(Safety.termsNeeded(Safety.TERMS_VERSION - 1), "an older version")
        assertFalse(Safety.termsNeeded(Safety.TERMS_VERSION))
    }

    @Test
    fun decide_termsComeFirst_thenTheBlockList() {
        val blocked = setOf("bad.example.org")
        assertEquals(Safety.Decision.NEEDS_TERMS, Safety.decide(0, emptySet(), "good.example.org"))
        assertEquals(Safety.Decision.NEEDS_TERMS, Safety.decide(0, blocked, "bad.example.org"))
        assertEquals(Safety.Decision.BLOCKED, Safety.decide(Safety.TERMS_VERSION, blocked, "BAD.example.org."))
        assertEquals(Safety.Decision.CONNECT, Safety.decide(Safety.TERMS_VERSION, blocked, "good.example.org"))
    }

    // The block list.

    @Test
    fun normalizeHost_trimsLowersAndDropsBracketsAndTrailingDot() {
        assertEquals("bbs.example.org", Safety.normalizeHost("  BBS.Example.ORG. "))
        assertEquals("2001:db8::1", Safety.normalizeHost("[2001:DB8::1]"))
        assertEquals("", Safety.normalizeHost("   "))
    }

    @Test
    fun blockedHostMatchesExactly_neverASubdomainOrSuffix() {
        val list = Safety.block(emptySet(), "BBS.example.org")
        assertEquals(setOf("bbs.example.org"), list)
        assertTrue(Safety.isBlocked(list, "bbs.example.org"))
        assertTrue(Safety.isBlocked(list, " Bbs.Example.Org. "))
        assertFalse(Safety.isBlocked(list, "example.org"))
        assertFalse(Safety.isBlocked(list, "evilbbs.example.org"))
        assertFalse(Safety.isBlocked(list, "x.bbs.example.org"))
        assertFalse(Safety.isBlocked(emptySet(), "bbs.example.org"))
    }

    @Test
    fun blockAndUnblock_keepOtherHosts_andIgnoreABlankHost() {
        val two = Safety.block(Safety.block(emptySet(), "a.example.org"), "b.example.org")
        assertEquals(setOf("a.example.org", "b.example.org"), two)
        assertEquals(setOf("b.example.org"), Safety.unblock(two, "A.EXAMPLE.ORG"))
        assertEquals(two, Safety.block(two, "  "))
        assertFalse(Safety.isBlocked(two, ""))
    }

    // The store.

    private fun <T> withStore(name: String, seed: (suspend (SafetyStore) -> Unit)? = null, block: suspend (SafetyStore) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            return runBlocking {
                val target = File(dir, "$name.preferences_pb")
                if (seed != null) {
                    // Seed through a throwaway store on another file, then copy, so the target is written once.
                    val seedFile = File(dir, "seed-$name.preferences_pb")
                    val seedScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
                    try {
                        val s = SafetyStore(PreferenceDataStoreFactory.create(scope = seedScope, produceFile = { seedFile }))
                        seed(s)
                        s.state.first()
                    } finally {
                        seedScope.cancel()
                    }
                    if (seedFile.exists()) seedFile.copyTo(target)
                }
                block(SafetyStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { target })))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun freshStore_hasNotAcceptedAndBlocksNothing() = withStore("fresh") { s ->
        assertEquals(SafetyState(0, emptySet()), s.state.first())
    }

    @Test
    fun acceptTerms_isStored() = withStore("accept") { s ->
        s.acceptTerms()
        assertEquals(Safety.TERMS_VERSION, s.state.first().termsAccepted)
        assertFalse(Safety.termsNeeded(s.state.first().termsAccepted))
    }

    @Test
    fun block_isStoredNormalized() = withStore("block") { s ->
        s.block(" BBS.Example.org ")
        assertEquals(setOf("bbs.example.org"), s.state.first().blocked)
    }

    @Test
    fun unblock_removesOnlyThatHost() = withStore("unblock", seed = { it.block("a.example.org"); it.block("b.example.org") }) { s ->
        s.unblock("A.example.org")
        assertEquals(setOf("b.example.org"), s.state.first().blocked)
    }
}
