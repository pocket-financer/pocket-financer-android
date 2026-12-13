package com.pocketfinancer.pipeline.sms

import android.content.res.AssetManager
import com.pocketfinancer.data.repository.SmsProcessingStore
import java.security.MessageDigest
import org.json.JSONObject

data class SmsContractArtifact(
    val contract: String,
    val path: String,
    val sha256: String
)

data class SmsContractAssetBinding(
    val releaseId: String,
    val manifestSha256: String,
    val duplicateWindowMs: Long,
    val artifactsByPath: Map<String, SmsContractArtifact>
) {
    fun sha256ForPath(path: String): String = artifactsByPath[path]?.sha256
        ?: error("Missing packaged contract asset: $path")
}

class SmsContractAssetIntegrityException(cause: Throwable? = null) :
    IllegalStateException(REASON_CODE, cause) {
    companion object {
        const val REASON_CODE = "operation_release_incompatible"
    }
}

/**
 * Verifies and loads the unified `pocketfinancer.alert-pipeline/2` contract assets
 * synchronized from `pocket-financer-intelligence`.
 */
object SmsContractAssets {
    const val ASSET_ROOT = "sms_processing"
    const val MANIFEST_CONTRACT = "pocketfinancer.contract-release-manifest/1"
    const val RELEASE_ID = "pocketfinancer.alert-pipeline/2"
    const val PERSISTENCE_POLICY_CONTRACT = "pocketfinancer.persistence-policy/2"
    const val PROCESSING_CONFIG_CONTRACT = "pocketfinancer.alert-pipeline/2"
    const val REVIEW_CASE_CONTRACT = "pocketfinancer.review-case/2"
    const val PROCESSING_RESULT_CONTRACT = "pocketfinancer.processing-result/3"
    const val PROCESSING_TRACE_CONTRACT = "pocketfinancer.processing-trace/3"
    const val EXTRACTOR_INPUT_CONTRACT = "pocketfinancer.alert-extractor-input/2"
    const val EXTRACTOR_OUTPUT_CONTRACT = "pocketfinancer.alert-extractor/2"
    const val ANALYSIS_CONTRACT = "pocketfinancer.alert-analysis/3"
    const val ACCOUNT_RESOLUTION_PROFILE_CONTRACT = "pocketfinancer.account-resolution-profile/2"
    const val DUPLICATE_WINDOW_MS = 300_000L

    const val PROMPT_PATH = "prompts/sms-extractor.txt"
    const val GRAMMAR_PATH = "grammars/sms-extractor.gbnf"
    const val CURRENCY_PROFILE_PATH = "profiles/currency.json"
    const val ACCOUNT_RESOLUTION_PROFILE_PATH = "profiles/account-resolution.json"
    const val APP_CATALOG_PROFILE_PATH = "profiles/app-catalog.json"
    const val EXTRACTOR_VALIDATION_PROFILE_PATH = "profiles/extractor-validation.json"
    const val PERSISTENCE_POLICY_PROFILE_PATH = "profiles/persistence-policy.json"
    const val REASON_CODES_PROFILE_PATH = "profiles/reason-codes.json"
    const val PROFILE_CORE_EN_PATH = "profiles/core-en.json"
    const val PROFILE_INDIA_PATH = "profiles/india.json"

    const val MANIFEST_SHA256 =
        "174bfe7f8b2182cd2c4200b34ea05d40762dcd20f42dcf2d28ed24d0fc55bba4"
    const val EXPECTED_MANIFEST_ARTIFACT_COUNT = 20
    const val EXPECTED_ANDROID_ARTIFACT_COUNT = 18

    private val IOS_ONLY_PATHS = setOf(
        "prompts/apple-fm-sms-extractor.txt",
        "schemas/apple-fm-flat.schema.json"
    )

    private val EXPECTED_ANDROID_SHA256_BY_PATH = mapOf(
        "grammars/sms-extractor.gbnf" to
            "ea57b32f71d75bd5ae0def1f6b5d71532a93c5614cc780dacbbf90f93de3181d",
        "profiles/account-resolution.json" to
            "775303f365c2a03fb94ef67b541116852937110fd8421acb846f01d3962863e6",
        "profiles/app-catalog.json" to
            "24ba4027e5b00edda63a22048cec757f2c48c6f91d79e0add9055e6a219dc88a",
        "profiles/core-en.json" to
            "29a4b6f5dd6e98797b6e1bb48a3aadb9e91fe59f7444c3d994c5468c72260c1e",
        "profiles/currency.json" to
            "94fa159566f49ba8eb61e3c76b5a325b75b32bac73a866988d26e64b15741ac1",
        "profiles/extractor-validation.json" to
            "dcb681af9dd9a5dad478c64c752a392a7dafb5992cac435d075d4d8e6f2e45f3",
        "profiles/india.json" to
            "1cb1a4d7431bb9fe141aa90d45bb3820a115942123668eb4efd6522a73ed0156",
        "profiles/persistence-policy.json" to
            "8ba6f01e0277147d5873d9f9fa80c07f0b690a85986cb56e4847e62f33bcd745",
        "profiles/reason-codes.json" to
            "11698aef623017f2f67b10bd2bc0f9bb4015082e8d2a53b35654de3637757f97",
        "prompts/sms-extractor.txt" to
            "f061ea0198d8eddcb3863d7a4b0bb659c7a6c66f7124b1b1165acf8fd189403f",
        "schemas/processing-config.schema.json" to
            "41fb2cd79f3a86554a684df78f0e91095760e638518eb24fdb623e9dc9d73d90",
        "schemas/processing-result.schema.json" to
            "f6496ff69548a47ab5114ef0fb7264f45ba045c73c9203ed683e42cb206e2dd8",
        "schemas/processing-trace.schema.json" to
            "8d7c5ceebe19c465c3a5984f8c7253b6829d19a46a3e70452d54518b9d6b1c4c",
        "schemas/review-case.schema.json" to
            "01cb40d1cf1efd49055d57f3937e967761f2f04a9a0c16294b6abbc50b59f1b1",
        "schemas/sms-analysis.schema.json" to
            "a31a8152e4b62154b79a476f495bdb651d415762b336803589c8620f7712feab",
        "schemas/sms-extractor-input.schema.json" to
            "f8c9d8fc61dd5328ea2bfada00001343ba19bd6e04b7cc60e4cdc4ccd67f7eef",
        "schemas/sms-extractor.schema.json" to
            "0de300bc425c57ab972b04acc956b5309afa818e1cf4fda32f7948834eae0bb1",
        "schemas/user-feedback.schema.json" to
            "8e902e1111f1f5c15fa8487895f83035e33a5048b50252a9c557e24f449d4fc2"
    )

    fun verify(assetManager: AssetManager): SmsContractAssetBinding = try {
        val manifestBytes = readLfAssetBytes(assetManager, "$ASSET_ROOT/release-manifest.json")
        check(sha256(manifestBytes) == MANIFEST_SHA256)
        val manifest = JSONObject(manifestBytes.toString(Charsets.UTF_8))
        check(manifest.getString("contract") == MANIFEST_CONTRACT)
        check(manifest.getString("release_id") == RELEASE_ID)
        val duplicateWindowMs = manifest.getLong("duplicate_window_ms")
        check(duplicateWindowMs == DUPLICATE_WINDOW_MS)
        val routingPolicy = manifest.getJSONObject("routing_policy")
        check(routingPolicy.getString("policy_contract") == PERSISTENCE_POLICY_CONTRACT)
        check(routingPolicy.getString("processing_config_contract") == PROCESSING_CONFIG_CONTRACT)
        check(routingPolicy.getString("review_contract") == REVIEW_CASE_CONTRACT)
        check(routingPolicy.getString("processing_result_contract") == PROCESSING_RESULT_CONTRACT)

        val entries = manifest.getJSONArray("artifacts")
        check(entries.length() == EXPECTED_MANIFEST_ARTIFACT_COUNT)
        val byPath = linkedMapOf<String, SmsContractArtifact>().apply {
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                val path = entry.getString("path")
                val contract = entry.getString("contract")
                val expectedHash = entry.getString("sha256")
                if (path in IOS_ONLY_PATHS) continue
                check(EXPECTED_ANDROID_SHA256_BY_PATH[path] == expectedHash) {
                    "Pinned contract asset digest mismatch for $path"
                }
                val assetBytes = readLfAssetBytes(assetManager, "$ASSET_ROOT/$path")
                check(sha256(assetBytes) == expectedHash) {
                    "Packaged contract asset digest mismatch for $path"
                }
                check(put(path, SmsContractArtifact(contract, path, expectedHash)) == null)
            }
        }
        check(byPath.size == EXPECTED_ANDROID_ARTIFACT_COUNT)
        check(byPath.keys == EXPECTED_ANDROID_SHA256_BY_PATH.keys)
        SmsContractAssetBinding(
            releaseId = RELEASE_ID,
            manifestSha256 = MANIFEST_SHA256,
            duplicateWindowMs = duplicateWindowMs,
            artifactsByPath = byPath
        )
    } catch (error: SmsContractAssetIntegrityException) {
        throw error
    } catch (error: Exception) {
        throw SmsContractAssetIntegrityException(error)
    }

    fun readExtractorPrompt(assetManager: AssetManager): String =
        readLfAssetText(assetManager, "$ASSET_ROOT/$PROMPT_PATH")

    fun readExtractorGrammar(assetManager: AssetManager): String =
        readLfAssetText(assetManager, "$ASSET_ROOT/$GRAMMAR_PATH")

    fun readProfileJson(assetManager: AssetManager, relativePath: String): String =
        readLfAssetText(assetManager, "$ASSET_ROOT/$relativePath")

    private fun readLfAssetText(assetManager: AssetManager, fullPath: String): String =
        readLfAssetBytes(assetManager, fullPath).toString(Charsets.UTF_8)

    private fun readLfAssetBytes(assetManager: AssetManager, fullPath: String): ByteArray =
        assetManager.open(fullPath).use { it.readBytes() }.also { bytes ->
            check(bytes.none { byte -> byte == '\r'.code.toByte() }) {
                "CRLF line ending detected in contract asset: $fullPath"
            }
        }

    internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    internal fun sha256(text: String): String = SmsProcessingStore.sha256(text)
}
