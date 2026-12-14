package com.barelybooting.rip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Product policy on the shipped manifest and backup rules: INTERNET is the only permission, there are no services,
 * receivers or providers (no background work), nothing is backed up or transferred. The checkers take text, so the
 * last tests drive them on fixtures that must fail (a checker that cannot fail proves nothing).
 */
class ManifestPolicyTest {

    private fun mainFile(rel: String): File =
        listOf(File("src/main/$rel"), File("app/src/main/$rel")).firstOrNull { it.exists() }
            ?: error("cannot find src/main/$rel from ${File(".").absolutePath}")

    private fun parse(xml: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(xml.byteInputStream()).documentElement

    private val ANDROID = "http://schemas.android.com/apk/res/android"

    fun permissions(manifestXml: String): List<String> {
        val nodes = parse(manifestXml).getElementsByTagName("uses-permission")
        return (0 until nodes.length).map { (nodes.item(it) as org.w3c.dom.Element).getAttributeNS(ANDROID, "name") }
    }

    fun componentTags(manifestXml: String): List<String> =
        listOf("service", "receiver", "provider").filter { parse(manifestXml).getElementsByTagName(it).length > 0 }

    fun allowBackup(manifestXml: String): String {
        val app = parse(manifestXml).getElementsByTagName("application").item(0) as org.w3c.dom.Element
        return app.getAttributeNS(ANDROID, "allowBackup")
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
    fun shippedManifest_requestsOnlyInternet_andDeclaresNoBackgroundComponents() {
        val xml = mainFile("AndroidManifest.xml").readText()
        assertEquals(listOf("android.permission.INTERNET"), permissions(xml))
        assertEquals(emptyList<String>(), componentTags(xml))
        assertEquals("false", allowBackup(xml))
        assertTrue(xml.contains("@xml/data_extraction_rules"))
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
        assertFalse(allowBackup(bad) == "false")
        val partial = """<data-extraction-rules><cloud-backup><exclude domain="root" path="."/></cloud-backup>
            <device-transfer/></data-extraction-rules>"""
        assertFalse(excludedDomains(partial, "cloud-backup").containsAll(REQUIRED_DOMAINS))
        assertTrue(excludedDomains(partial, "device-transfer").isEmpty())
    }
}
