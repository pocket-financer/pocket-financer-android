package com.pocketfinancer.pipeline.sms

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verify APK bytes, since JVM-only tests cannot catch Windows asset packaging drift. */
@RunWith(AndroidJUnit4::class)
class PackagedSmsContractTest {
    @Test fun smsPipelineBundleRetainsManifestPathsAndBytes() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets

        val binding = SmsContractAssets.verify(assets)

        assertEquals(SmsContractAssets.RELEASE_ID, binding.releaseId)
        assertEquals(SmsContractAssets.MANIFEST_SHA256, binding.manifestSha256)
        assertEquals(SmsContractAssets.DUPLICATE_WINDOW_MS, binding.duplicateWindowMs)
        assertEquals(
            "operation_release_incompatible",
            SmsContractAssetIntegrityException.REASON_CODE
        )
        assertEquals(
            SmsContractAssets.EXPECTED_ANDROID_ARTIFACT_COUNT,
            binding.artifactsByPath.size
        )
        assertTrue(SmsContractAssets.readExtractorPrompt(assets).isNotBlank())
        assertTrue(SmsContractAssets.readExtractorGrammar(assets).contains("root ::="))
        val validationProfile = JSONObject(
            SmsContractAssets.readProfileJson(
                assets,
                SmsContractAssets.EXTRACTOR_VALIDATION_PROFILE_PATH
            )
        )
        assertFalse(
            validationProfile.getJSONObject("span_coordinates")
                .getBoolean("strict_coordinates_default")
        )
        val configSchema = JSONObject(
            SmsContractAssets.readProfileJson(assets, "schemas/processing-config.schema.json")
        )
        assertTrue(
            configSchema.getJSONObject("properties")
                .getJSONObject("extractor")
                .getJSONObject("properties")
                .has("strict_span_coordinates")
        )
    }
}
