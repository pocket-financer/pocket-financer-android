package com.pocketfinancer.pipeline.sms

import com.pocketfinancer.inference.CandidateSelectorRuntimeProfile
import com.pocketfinancer.inference.DefaultDirectCandidateSelector
import com.pocketfinancer.inference.DirectCandidateSelectorRequest
import com.pocketfinancer.inference.DirectCandidateSelectorResult
import com.pocketfinancer.inference.SlmLease
import com.pocketfinancer.inference.SlmTokenCallback
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONObject

/**
 * `alert-extractor-input/2` extraction transport. The analyzer payload is advisory context only;
 * validation always grounds the returned values in the complete immutable alert text.
 */
fun interface DirectSmsExtractor {
    suspend fun extract(lease: SlmLease, request: DirectSmsExtractorRequest): DirectCandidateSelectorResult
}

data class DirectSmsExtractorRequest(
    val source: String,
    val senderFamily: String,
    val primaryCurrency: String,
    val profileIds: List<String>,
    val advisoryEvidence: JSONArray,
    val prompt: String,
    val grammar: String,
    val jsonCallback: SlmTokenCallback? = null,
    val sourceChannel: String = "sms",
    val sourceAppId: String? = null,
    val sourceAppDisplayName: String? = null
) {
    fun payload(): String = CanonicalAndroidJson.stringify(
        JSONObject()
            .put("contract", SmsContractAssets.EXTRACTOR_INPUT_CONTRACT)
            .put("output_contract", SmsContractAssets.EXTRACTOR_OUTPUT_CONTRACT)
            .put("message", source)
            .put("sender_family", senderFamily)
            .put("source_channel", sourceChannel)
            .put("source_app_id", sourceAppId ?: JSONObject.NULL)
            .put("source_app_display_name", sourceAppDisplayName ?: JSONObject.NULL)
            .put("primary_currency", primaryCurrency)
            .put("enabled_profile_ids", JSONArray(profileIds))
            .put("advisory_evidence", advisoryEvidence)
            .put(
                "output_rules",
                JSONObject()
                    .put("one_json_document", true)
                    .put("decisions", JSONArray(listOf("none", "abstain", "posted")))
                    .put(
                        "posted_required_fields",
                        JSONArray(listOf("amount", "direction", "account", "counterparty"))
                    )
                    .put("source_spans", "zero_based_half_open_unicode_scalars")
                    .put("transaction_time_forbidden", true)
            )
    )
}

class DefaultDirectSmsExtractor @Inject constructor(
    private val transport: DefaultDirectCandidateSelector
) : DirectSmsExtractor {
    override suspend fun extract(
        lease: SlmLease,
        request: DirectSmsExtractorRequest
    ): DirectCandidateSelectorResult = transport.select(
        lease,
        DirectCandidateSelectorRequest(
            prompt = request.prompt,
            candidatePayloadJson = request.payload(),
            grammar = request.grammar,
            profile = CandidateSelectorRuntimeProfile(),
            jsonCallback = request.jsonCallback
        )
    )
}
