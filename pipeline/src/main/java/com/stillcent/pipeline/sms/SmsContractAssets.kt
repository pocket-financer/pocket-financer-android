package com.stillcent.pipeline.sms

import android.content.res.AssetManager
import com.stillcent.data.repository.SmsProcessingStore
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
 * Verifies and loads the unified `stillcent.alert-pipeline/2` contract assets
 * synchronized from `stillcent-intelligence`.
 */
object SmsContractAssets {
    const val ASSET_ROOT = "sms_processing"
    const val MANIFEST_CONTRACT = "stillcent.contract-release-manifest/1"
    const val RELEASE_ID = "stillcent.alert-pipeline/2"
    const val PERSISTENCE_POLICY_CONTRACT = "stillcent.persistence-policy/2"
    const val PROCESSING_CONFIG_CONTRACT = "stillcent.alert-pipeline/2"
    const val REVIEW_CASE_CONTRACT = "stillcent.review-case/2"
    const val PROCESSING_RESULT_CONTRACT = "stillcent.processing-result/3"
    const val PROCESSING_TRACE_CONTRACT = "stillcent.processing-trace/3"
    const val EXTRACTOR_INPUT_CONTRACT = "stillcent.alert-extractor-input/2"
    const val EXTRACTOR_OUTPUT_CONTRACT = "stillcent.alert-extractor/2"
    const val ANALYSIS_CONTRACT = "stillcent.alert-analysis/3"
    const val ACCOUNT_RESOLUTION_PROFILE_CONTRACT = "stillcent.account-resolution-profile/2"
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
        "2e5b27bc2536df56a5377459eed2148e2af95674115afd37d4ce59277c85e741"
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
            "99a4638f81819e0c63d13586385bf2a09b61196d2cb78346c88a073c9c5a19ef",
        "profiles/app-catalog.json" to
            "21d83e140970e75da8be3014b2d52e523937a580861aa519e7d71d0f55dc6c5f",
        "profiles/core-en.json" to
            "7c9b09477bf9941e56b71b24324af0424e7420064e516cfafb8fd4297bdf909b",
        "profiles/currency.json" to
            "a0ba5f8f5ec7cd441fb569f39bd627180aa7311611350e39d1dadfaa1e54757a",
        "profiles/extractor-validation.json" to
            "4ae6e35fdf91091a49e6f4a86216b11a4d093f991738f04601b8c3355aa94a26",
        "profiles/india.json" to
            "82cb2cd5f9f77035679bf3dbae94d47fd918b1adc656621d1de6c53829c62309",
        "profiles/persistence-policy.json" to
            "ce945014ff863f1a92089e00be1292959fc25afe471695c801f6e4907d66389f",
        "profiles/reason-codes.json" to
            "ca08cc72b263d65408d65c69769e278f833a35b7d81f05af701151de6ae50146",
        "prompts/sms-extractor.txt" to
            "7f80e3acbc50a0b6fb09dd0f58c56cae801859cd39ac20b25679ad0362b58b43",
        "schemas/processing-config.schema.json" to
            "93dcdd05547e904b6b955cc321c1c81ad6d810747c50084eb7fb6ee543dae97e",
        "schemas/processing-result.schema.json" to
            "1a38eab921fd57099c8c521f18d433e82c8ee2d772d182c5b216b2d9df508603",
        "schemas/processing-trace.schema.json" to
            "3ca5c1b06be2996b81048b2d881494b7a7b6b73943e28f7b899ce70c5580af43",
        "schemas/review-case.schema.json" to
            "555374f90fcf967426fc6868a554a68f1040544a40043f6a37d1fd79b51f1e0e",
        "schemas/sms-analysis.schema.json" to
            "def03a158da8116085471ac3c942f14f73f95f76fdac05cf8eef0427bb258ce9",
        "schemas/sms-extractor-input.schema.json" to
            "dac705a88e0fa8e45fbca31f7a5021ad83dc863a506b8573ffd3d44867d7f9e1",
        "schemas/sms-extractor.schema.json" to
            "852d8dfa24db9c843b54c76813423853b51d78b46c86ad10376e43afbfd29f7d",
        "schemas/user-feedback.schema.json" to
            "547e152ddd57323be845f716d4cb8f3520c9a23fc2c12e89dd733b312cdf300b"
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
