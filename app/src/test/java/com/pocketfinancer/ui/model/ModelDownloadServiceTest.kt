package com.pocketfinancer.ui.model

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class ModelDownloadServiceTest {

    @Test
    fun `checkDiskHeadroom blocks when free space is below required plus 250 MB`() {
        val requiredBytes = 385L * 1024L * 1024L
        val insufficientAvailable = requiredBytes + (200L * 1024L * 1024L)

        val result = ModelDownloadPreflight.checkDiskHeadroom(
            targetDir = File("/tmp"),
            requiredModelBytes = requiredBytes,
            availableBytesOverride = insufficientAvailable
        )

        assertTrue(result is ModelDownloadPreflight.Result.InsufficientSpace)
        val blocked = result as ModelDownloadPreflight.Result.InsufficientSpace
        assertTrue(blocked.neededMb >= 635L)
        assertTrue(blocked.message.contains("Not enough storage"))
    }

    @Test
    fun `checkDiskHeadroom passes when free space meets required plus 250 MB`() {
        val requiredBytes = 385L * 1024L * 1024L
        val enoughAvailable = requiredBytes + ModelDownloadPreflight.DISK_HEADROOM_BYTES

        val result = ModelDownloadPreflight.checkDiskHeadroom(
            targetDir = File("/tmp"),
            requiredModelBytes = requiredBytes,
            availableBytesOverride = enoughAvailable
        )

        assertTrue(result is ModelDownloadPreflight.Result.Ok)
        val ok = result as ModelDownloadPreflight.Result.Ok
        assertEquals(requiredBytes + ModelDownloadPreflight.DISK_HEADROOM_BYTES, ok.neededBytes)
    }

    @Test
    fun `manifests declare dataSync ModelDownloadService, directBootAware false listener, and zero QUERY_ALL_PACKAGES`() {
        val projectRoot = locateAndroidRoot()
        val appManifest = File(projectRoot, "app/src/main/AndroidManifest.xml")
        val notifManifest = File(projectRoot, "notifications/src/main/AndroidManifest.xml")
        val smsManifest = File(projectRoot, "sms/src/main/AndroidManifest.xml")
        val pipelineManifest = File(projectRoot, "pipeline/src/main/AndroidManifest.xml")
        val dataManifest = File(projectRoot, "data/src/main/AndroidManifest.xml")

        val mergedManifest = File(
            projectRoot,
            "app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"
        )
        val allManifests = listOf(appManifest, notifManifest, smsManifest, pipelineManifest, dataManifest) +
            listOfNotNull(mergedManifest.takeIf { it.exists() })
        for (manifest in allManifests) {
            assertTrue("Missing manifest ${manifest.path}", manifest.exists())
            val doc = parseXml(manifest)
            val perms = doc.getElementsByTagName("uses-permission")
            for (i in 0 until perms.length) {
                val permName = (perms.item(i) as Element).getAttribute("android:name")
                assertFalse(
                    "QUERY_ALL_PACKAGES permission must never appear in ${manifest.path}",
                    permName.contains("QUERY_ALL_PACKAGES")
                )
            }
        }

        val appDoc = parseXml(appManifest)
        val services = appDoc.getElementsByTagName("service")
        var foundModelDownloadService = false
        for (i in 0 until services.length) {
            val el = services.item(i) as Element
            if (el.getAttribute("android:name").endsWith("ModelDownloadService")) {
                foundModelDownloadService = true
                assertEquals("dataSync", el.getAttribute("android:foregroundServiceType"))
                assertEquals("false", el.getAttribute("android:exported"))
            }
        }
        assertTrue("ModelDownloadService must be declared in app manifest", foundModelDownloadService)

        val notifDoc = parseXml(notifManifest)
        val notifServices = notifDoc.getElementsByTagName("service")
        var foundListener = false
        for (i in 0 until notifServices.length) {
            val el = notifServices.item(i) as Element
            if (el.getAttribute("android:name").endsWith("FinancialNotificationListenerService")) {
                foundListener = true
                assertEquals("false", el.getAttribute("android:directBootAware"))
                assertEquals(
                    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                    el.getAttribute("android:permission")
                )
            }
        }
        assertTrue("FinancialNotificationListenerService must be declared", foundListener)

        val queriesText = notifManifest.readText()
        assertTrue(queriesText.contains("<queries>"))
        assertTrue(queriesText.contains("android.intent.action.MAIN"))
        assertTrue(queriesText.contains("android.intent.category.LAUNCHER"))
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
    }.newDocumentBuilder().parse(file)

    private fun locateAndroidRoot(): File {
        var dir: File? = File(".").canonicalFile
        while (dir != null) {
            if (File(dir, "app/src/main/AndroidManifest.xml").exists()) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate pocket-financer-android root from working directory")
    }
}
