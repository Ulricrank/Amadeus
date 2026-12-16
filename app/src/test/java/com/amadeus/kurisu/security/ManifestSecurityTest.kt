package com.amadeus.kurisu.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Validates Security & Permission policy for Amadeus Kurisu Online:
 * 1. Declares INTERNET and ACCESS_NETWORK_STATE cleanly (without tools:node="remove").
 * 2. Prohibits unrequested invasive permissions (READ_SMS, WRITE_CONTACTS, ACCESS_FINE_LOCATION, READ_CALL_LOG).
 * 3. Preserves allowBackup="false" and dataExtractionRules.
 * 4. Guarantees ZERO hardcoded API keys in Kotlin/Java sources or XML resources.
 */
class ManifestSecurityTest {

    companion object {
        private val FORBIDDEN_PERMISSIONS = listOf(
            "android.permission.READ_SMS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.READ_CALL_LOG"
        )

        private val HARDCODED_SECRET_PATTERNS = listOf(
            Regex("""AIza[0-9A-Za-z\-_]{35}"""),
            Regex("""sk-[A-Za-z0-9]{20,}"""),
            Regex("""(?i)(?:gemini_api_key|api_key|apiKey)\s*[:=]\s*"[A-Za-z0-9_\-]{16,}""""),
            Regex("""(?i)x-goog-api-key\s*[:=]\s*"[A-Za-z0-9_\-]{16,}"""")
        )
    }

    @Test
    fun testOnlineNetworkPermissionsDeclaredAndNotRemoved() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())
        val content = manifestFile.readText()
        val lines = content.lines()

        assertTrue(
            "Online build must declare android.permission.INTERNET",
            lines.any { it.contains("android.permission.INTERNET") && !it.contains("tools:node=\"remove\"") }
        )
        assertTrue(
            "Online build must declare android.permission.ACCESS_NETWORK_STATE",
            lines.any { it.contains("android.permission.ACCESS_NETWORK_STATE") && !it.contains("tools:node=\"remove\"") }
        )
        assertFalse(
            "Online build must NOT strip INTERNET via tools:node=\"remove\"",
            content.contains("android.permission.INTERNET\" tools:node=\"remove\"", ignoreCase = true)
        )
    }

    @Test
    fun testInvasiveUnrequestedPermissionsAreAbsent() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        val content = manifestFile.readText()

        for (perm in FORBIDDEN_PERMISSIONS) {
            assertFalse(
                "Manifest must NOT declare invasive unrequested permission $perm",
                content.contains(perm)
            )
        }

        val mergedRoot = File("build/intermediates/merged_manifests")
        if (mergedRoot.exists()) {
            val manifestFiles = mergedRoot.walkTopDown()
                .filter { it.isFile && it.name == "AndroidManifest.xml" }
                .toList()
            for (mergedFile in manifestFiles) {
                val mergedContent = mergedFile.readText()
                assertTrue(
                    "Merged manifest ${mergedFile.path} must preserve INTERNET permission",
                    mergedContent.lines().any {
                        it.contains("android.permission.INTERNET") && !it.contains("tools:node=\"remove\"")
                    }
                )
                for (perm in FORBIDDEN_PERMISSIONS) {
                    assertFalse(
                        "Merged manifest ${mergedFile.path} must NOT contain forbidden permission $perm",
                        mergedContent.contains(perm)
                    )
                }
            }
        }
    }

    @Test
    fun testBackupPreventionRulesPreserved() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        val content = manifestFile.readText()

        assertTrue(
            "AndroidManifest.xml must declare dataExtractionRules for backup prevention",
            content.contains("@xml/data_extraction_rules")
        )
        assertTrue(
            "AndroidManifest.xml must explicitly disable allowBackup",
            content.contains("android:allowBackup=\"false\"")
        )

        val rulesFile = File("src/main/res/xml/data_extraction_rules.xml")
        assertTrue("data_extraction_rules.xml must exist", rulesFile.exists())
        val rulesContent = rulesFile.readText()
        assertTrue("Cloud backup must be excluded", rulesContent.contains("<cloud-backup>"))
        assertTrue("Device transfer must be excluded", rulesContent.contains("<device-transfer>"))
    }

    @Test
    fun testZeroHardcodedApiKeysInSourceAndXmlResources() {
        val scanRoots = listOf(File("src/main/java"), File("src/main/res"))
        val violations = mutableListOf<String>()

        for (root in scanRoots) {
            if (!root.exists()) continue
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }
                .forEach { file ->
                    val text = file.readText()
                    for (pattern in HARDCODED_SECRET_PATTERNS) {
                        val match = pattern.find(text)
                        if (match != null) {
                            violations.add("${file.path}: matched ${pattern.pattern}")
                        }
                    }
                }
        }

        assertTrue(
            "No hardcoded API keys allowed in source or XML resources: $violations",
            violations.isEmpty()
        )
    }
}
