package com.pocketfinancer.notifications

import android.app.Notification
import android.content.res.Resources
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification

/**
 * Pure extractor for Android [StatusBarNotification] payloads.
 *
 * Enforces:
 * - Self-package drop (`packageName == selfPackageName`)
 * - Ongoing / foreground-service & `FLAG_GROUP_SUMMARY` drop
 * - Android 15/16 sensitive-content redaction detection (`redacted_notification_message`)
 * - `EXTRA_TITLE` + `EXTRA_BIG_TEXT` / `EXTRA_TEXT` / `MessagingStyle` extraction
 * - Canonical `alert-extractor-input/2` formatting: `[<App Name>]\n<Title>\n<Body>`
 */
object NotificationPayloadExtractor {

    sealed interface Outcome {
        data class Dropped(val reason: String) : Outcome
        data class SensitiveRedacted(val packageName: String) : Outcome
        data class Extracted(
            val packageName: String,
            val notificationKey: String?,
            val appDisplayName: String,
            val sourceChannel: String,
            val title: String?,
            val body: String,
            val canonicalText: String,
            val postTime: Long,
            val contentHash: String
        ) : Outcome
    }

    data class RawPayload(
        val packageName: String,
        val notificationKey: String?,
        val postTime: Long,
        val flags: Int,
        val category: String?,
        val title: String?,
        val bigText: String?,
        val text: String?,
        val subText: String?,
        val messagingLines: List<String> = emptyList(),
        val containsSensitiveContentFlag: Boolean = false
    )

    fun extractFromStatusBarNotification(
        sbn: StatusBarNotification,
        selfPackageName: String,
        appDisplayName: String,
        appCategory: String = "other",
        systemResources: Resources? = runCatching { Resources.getSystem() }.getOrNull()
    ): Outcome {
        val notification = sbn.notification ?: return Outcome.Dropped("null_notification")
        val extras = notification.extras ?: Bundle.EMPTY
        val raw = RawPayload(
            packageName = sbn.packageName.orEmpty(),
            notificationKey = sbn.key,
            postTime = sbn.postTime,
            flags = notification.flags,
            category = notification.category,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            messagingLines = extractMessagingStyleLines(extras),
            containsSensitiveContentFlag = extras.getBoolean("android.contains.sensitiveContent", false)
        )
        return extract(
            raw = raw,
            selfPackageName = selfPackageName,
            appDisplayName = appDisplayName,
            appCategory = appCategory,
            redactedPlaceholder = resolveSystemRedactedString(systemResources)
        )
    }

    fun extract(
        raw: RawPayload,
        selfPackageName: String,
        appDisplayName: String,
        appCategory: String = "other",
        redactedPlaceholder: String? = null
    ): Outcome {
        if (raw.packageName.isBlank()) return Outcome.Dropped("blank_package")
        if (raw.packageName == selfPackageName) return Outcome.Dropped("self_package")
        if (raw.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            return Outcome.Dropped("group_summary")
        }
        if (raw.flags and Notification.FLAG_ONGOING_EVENT != 0 ||
            raw.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
        ) {
            return Outcome.Dropped("ongoing")
        }

        val cleanTitle = raw.title?.trim()?.takeIf { it.isNotEmpty() }
        val chosenBody = when {
            raw.messagingLines.isNotEmpty() -> raw.messagingLines.joinToString("\n").trim()
            !raw.bigText.isNullOrBlank() -> raw.bigText.trim()
            !raw.text.isNullOrBlank() -> raw.text.trim()
            !raw.subText.isNullOrBlank() -> raw.subText.trim()
            else -> ""
        }

        if (isSensitiveRedacted(raw, cleanTitle, chosenBody, redactedPlaceholder)) {
            return Outcome.SensitiveRedacted(raw.packageName)
        }

        if (chosenBody.isBlank() && cleanTitle.isNullOrBlank()) {
            return Outcome.Dropped("empty_payload")
        }

        val effectiveBody = chosenBody.ifBlank { cleanTitle.orEmpty() }
        val includeTitle = cleanTitle != null &&
            !cleanTitle.equals(effectiveBody, ignoreCase = true) &&
            !effectiveBody.startsWith(cleanTitle, ignoreCase = true) &&
            !cleanTitle.equals(appDisplayName, ignoreCase = true)

        val canonicalText = buildString {
            append('[')
            append(appDisplayName.trim().ifEmpty { raw.packageName })
            append(']')
            if (includeTitle) {
                append('\n')
                append(cleanTitle)
            }
            append('\n')
            append(effectiveBody)
        }

        val sourceChannel = if (
            appCategory.equals("mail", ignoreCase = true) ||
            raw.category == Notification.CATEGORY_EMAIL
        ) {
            "email_notification"
        } else {
            "app_notification"
        }

        val hashInput = "${raw.packageName}\u0000${cleanTitle.orEmpty()}\u0000$effectiveBody"
        val contentHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(hashInput.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        return Outcome.Extracted(
            packageName = raw.packageName,
            notificationKey = raw.notificationKey,
            appDisplayName = appDisplayName.trim().ifEmpty { raw.packageName },
            sourceChannel = sourceChannel,
            title = if (includeTitle) cleanTitle else null,
            body = effectiveBody,
            canonicalText = canonicalText,
            postTime = raw.postTime,
            contentHash = contentHash
        )
    }

    internal fun resolveSystemRedactedString(resources: Resources?): String? {
        if (resources == null) return null
        return runCatching {
            val id = resources.getIdentifier("redacted_notification_message", "string", "android")
            if (id != 0) resources.getString(id).trim().takeIf { it.isNotEmpty() } else null
        }.getOrNull()
    }

    private fun isSensitiveRedacted(
        raw: RawPayload,
        title: String?,
        body: String,
        systemRedacted: String?
    ): Boolean {
        val candidates = listOfNotNull(
            systemRedacted,
            "Sensitive notification content hidden",
            "Notification content hidden"
        )
        val combined = listOfNotNull(title, body).joinToString(" ").trim()
        if (candidates.any { placeholder ->
                body.equals(placeholder, ignoreCase = true) ||
                    title.equals(placeholder, ignoreCase = true) ||
                    combined.equals(placeholder, ignoreCase = true)
            }
        ) {
            return true
        }
        return raw.containsSensitiveContentFlag && body.isBlank()
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingStyleLines(extras: Bundle): List<String> {
        val rawMessages: Array<Parcelable>? = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (rawMessages.isNullOrEmpty()) return emptyList()
        return rawMessages.mapNotNull { parcelable ->
            val bundle = parcelable as? Bundle ?: return@mapNotNull null
            val text = bundle.getCharSequence("text")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val sender = bundle.getCharSequence("sender")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (sender != null && !text.startsWith(sender, ignoreCase = true)) {
                "$sender: $text"
            } else {
                text
            }
        }
    }
}
