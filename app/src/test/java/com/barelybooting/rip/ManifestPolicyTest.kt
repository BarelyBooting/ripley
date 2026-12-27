package com.barelybooting.rip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Product policy on the shipped manifest and backup rules: INTERNET and what one foreground service needs are the
 * only permissions; that service (SessionService, 0.9.2) runs only while a session is open; no receivers or providers, nothing is backed up or transferred. The checkers take text, so the
 * last tests drive them on fixtures that must fail (a checker that cannot fail proves nothing).
 */
class ManifestPolicyTest {

    private fun mainFile(rel: String): File =
        listOf(File("src/main/$rel"), File("app/src/main/$rel")).firstOrNull { it.exists() }
            ?: error("cannot find src/main/$rel from ${File(".").absolutePath}")

    private fun parse(xml: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(xml.byteInputStream()).documentElement

    private val ANDROID = "http://schemas.android.com/apk/res/android"
    private val TOOLS = "http://schemas.android.com/tools"

    fun permissions(manifestXml: String): List<String> {
        val nodes = parse(manifestXml).getElementsByTagName("uses-permission")
        return (0 until nodes.length).map { (nodes.item(it) as org.w3c.dom.Element).getAttributeNS(ANDROID, "name") }
    }

    /**
     * Component kinds the manifest declares. A provider that only edits a library's declaration in the merged manifest
     * (tools:node="merge", every child tools:node="remove") declares nothing and is not counted (#20).
     */
    fun componentTags(manifestXml: String): List<String> {
        val doc = parse(manifestXml)
        return listOf("service", "receiver", "provider").filter { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).any { !(tag == "provider" && onlyRemoves(nodes.item(it) as org.w3c.dom.Element)) }
        }
    }

    private fun children(e: org.w3c.dom.Element): List<org.w3c.dom.Element> =
        (0 until e.childNodes.length).map { e.childNodes.item(it) }.filterIsInstance<org.w3c.dom.Element>()

    private fun onlyRemoves(e: org.w3c.dom.Element): Boolean =
        e.getAttributeNS(TOOLS, "node") == "merge" &&
            children(e).isNotEmpty() && children(e).all { it.getAttributeNS(TOOLS, "node") == "remove" }

    /** Startup initializers the manifest removes from androidx.startup's InitializationProvider. */
    fun removedInitializers(manifestXml: String): Set<String> {
        val nodes = parse(manifestXml).getElementsByTagName("provider")
        return (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .filter { it.getAttributeNS(ANDROID, "name") == "androidx.startup.InitializationProvider" }
            .flatMap { children(it) }
            .filter { it.tagName == "meta-data" && it.getAttributeNS(TOOLS, "node") == "remove" }
            .map { it.getAttributeNS(ANDROID, "name") }.toSet()
    }

    fun allowBackup(manifestXml: String): String {
        val app = parse(manifestXml).getElementsByTagName("application").item(0) as org.w3c.dom.Element
        return app.getAttributeNS(ANDROID, "allowBackup")
    }

    private val PERMISSIONS = listOf("INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE").map { "android.permission.$it" }

    /** "name|exported|type" for each service. */
    fun services(manifestXml: String): List<String> {
        val nodes = parse(manifestXml).getElementsByTagName("service")
        return (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .map { e -> listOf("name", "exported", "foregroundServiceType").joinToString("|") { e.getAttributeNS(ANDROID, it) } }
    }

    private val REQUIRED_DOMAINS = setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file")

    /** Domains excluded with path "." in the given section ("cloud-backup" or "device-transfer"). */
    fun excludedDomains(rulesXml: String, section: String): Set<String> {
        val sec = parse(rulesXml).getElementsByTagName(section).item(0) as org.w3c.dom.Element
        val ex = sec.getElementsByTagName("exclude")
        return (0 until ex.length).map { ex.item(it) as org.w3c.dom.Element }
            .filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }.toSet()
    }

    @Test
    fun shippedManifest_requestsOnlyInternetAndTheSessionService() {
        val xml = mainFile("AndroidManifest.xml").readText()
        assertEquals(PERMISSIONS, permissions(xml))
        assertEquals(listOf("service"), componentTags(xml))
        assertEquals(listOf(".session.SessionService|false|specialUse"), services(xml))
        assertEquals("false", allowBackup(xml))
        assertTrue(xml.contains("@xml/data_extraction_rules"))
    }

    /**
     * #20: the emoji2 initializer can fetch a downloadable font through Google Play services, a request the user did
     * not choose. The source manifest removes it; the merged manifest is checked with aapt2 on a built APK.
     */
    @Test
    fun shippedManifest_removesTheEmojiInitializer() {
        val xml = mainFile("AndroidManifest.xml").readText()
        assertTrue(
            "androidx.emoji2.text.EmojiCompatInitializer" in removedInitializers(xml),
            "the emoji2 initializer is not removed",
        )
    }

    @Test
    fun shippedBackupRules_excludeEveryDomainFromBothBackupAndTransfer() {
        val xml = mainFile("res/xml/data_extraction_rules.xml").readText()
        assertEquals(REQUIRED_DOMAINS, excludedDomains(xml, "cloud-backup") intersect REQUIRED_DOMAINS)
        assertEquals(REQUIRED_DOMAINS, excludedDomains(xml, "device-transfer") intersect REQUIRED_DOMAINS)
    }

    @Test
    fun checkers_failOnFixturesThatBreakThePolicy() {
        val bad = """<manifest xmlns:android="$ANDROID">
            <uses-permission android:name="android.permission.INTERNET"/>
            <uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
            <application android:allowBackup="true"><service android:name=".S"/></application></manifest>"""
        assertEquals(2, permissions(bad).size)
        assertEquals(listOf("service"), componentTags(bad))
        assertEquals(listOf(".S||"), services(bad))
        assertFalse(allowBackup(bad) == "false")
        val partial = """<data-extraction-rules><cloud-backup><exclude domain="root" path="."/></cloud-backup>
            <device-transfer/></data-extraction-rules>"""
        assertFalse(excludedDomains(partial, "cloud-backup").containsAll(REQUIRED_DOMAINS))
        assertTrue(excludedDomains(partial, "device-transfer").isEmpty())
        // A provider counts unless it only removes entries from a library's declaration.
        val removal = """<manifest xmlns:android="$ANDROID" xmlns:tools="$TOOLS"><application>
            <provider android:name="androidx.startup.InitializationProvider" tools:node="merge">
            <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" tools:node="remove"/></provider>
            </application></manifest>"""
        assertEquals(emptyList<String>(), componentTags(removal))
        assertEquals(setOf("androidx.emoji2.text.EmojiCompatInitializer"), removedInitializers(removal))
        val adds = removal.replace("tools:node=\"remove\"", "android:value=\"androidx.startup\"")
        assertEquals(listOf("provider"), componentTags(adds))
        assertTrue(removedInitializers(adds).isEmpty())
        val declares = """<manifest xmlns:android="$ANDROID" xmlns:tools="$TOOLS"><application>
            <provider android:name=".P" android:authorities="x"/></application></manifest>"""
        assertEquals(listOf("provider"), componentTags(declares))
        val emptyMerge = """<manifest xmlns:android="$ANDROID" xmlns:tools="$TOOLS"><application>
            <provider android:name=".P" tools:node="merge"/></application></manifest>"""
        assertEquals(listOf("provider"), componentTags(emptyMerge))
    }
}
