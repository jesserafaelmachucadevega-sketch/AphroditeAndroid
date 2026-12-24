package com.aphrodite.feature.contacts

import com.aphrodite.core.database.entity.ContactEntity
import java.util.UUID

/** Parsed vCard fields for CardDAV sync. */
data class ParsedVCard(
    val uid: String,
    val displayName: String,
    val email: String?,
    val phone: String?,
    val organization: String?,
    val title: String?,
    val notes: String?,
)

/**
 * Minimal vCard 3.0 / 4.0 parser and serializer for CardDAV sync.
 *
 * Handles RFC line unfolding, parameterised properties (`EMAIL;TYPE=WORK:`), escaped delimiters,
 * and falls back to `N:` when `FN:` is missing.
 */
object VCardCodec {

    fun parseCards(vcf: String): List<ParsedVCard> {
        val lines = unfoldLines(vcf)
        val cards = mutableListOf<ParsedVCard>()
        var inCard = false
        val props = mutableListOf<Pair<String, String>>()

        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed.equals("BEGIN:VCARD", ignoreCase = true) -> {
                    inCard = true
                    props.clear()
                }
                trimmed.equals("END:VCARD", ignoreCase = true) -> {
                    if (inCard) buildCard(props)?.let { cards += it }
                    inCard = false
                    props.clear()
                }
                inCard -> {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim()
                        val value = line.substring(colon + 1)
                        props += key to value
                    }
                }
            }
        }
        return cards
    }

    fun serialize(contact: ContactEntity): String = buildString {
        append("BEGIN:VCARD\r\n")
        append("VERSION:3.0\r\n")
        append("UID:").append(contact.uid).append("\r\n")
        append("FN:").append(escape(contact.displayName)).append("\r\n")
        val parts = contact.displayName.trim().split(Regex("\\s+"), limit = 2)
        val given = parts.firstOrNull().orEmpty()
        val family = parts.getOrNull(1).orEmpty()
        append("N:").append(escape(family)).append(';').append(escape(given)).append(";;;\r\n")
        contact.email?.takeIf { it.isNotBlank() }?.let {
            append("EMAIL;TYPE=INTERNET:").append(it.trim()).append("\r\n")
        }
        contact.phone?.takeIf { it.isNotBlank() }?.let {
            append("TEL;TYPE=CELL:").append(it.trim()).append("\r\n")
        }
        contact.organization?.takeIf { it.isNotBlank() }?.let {
            append("ORG:").append(escape(it.trim())).append("\r\n")
        }
        contact.title?.takeIf { it.isNotBlank() }?.let {
            append("TITLE:").append(escape(it.trim())).append("\r\n")
        }
        contact.notes?.takeIf { it.isNotBlank() }?.let {
            append("NOTE:").append(escape(it.trim())).append("\r\n")
        }
        append("END:VCARD\r\n")
    }

    private fun buildCard(props: List<Pair<String, String>>): ParsedVCard? {
        var uid: String? = null
        var fn: String? = null
        var structuredName: String? = null
        var email: String? = null
        var phone: String? = null
        var org: String? = null
        var title: String? = null
        var notes: String? = null

        for ((rawKey, value) in props) {
            // Strip optional vCard item group prefix like `item1.EMAIL;TYPE=HOME`.
            val propName = rawKey.substringBefore(';').substringAfter('.').uppercase()
            val cleaned = unescape(value.trim())
            when (propName) {
                "UID" -> uid = cleaned
                "FN" -> if (fn.isNullOrBlank()) fn = cleaned
                "N" -> {
                    val parts = value.split(';').map { unescape(it.trim()) }
                    val family = parts.getOrNull(0).orEmpty()
                    val given = parts.getOrNull(1).orEmpty()
                    val combined = listOf(given, family).filter { it.isNotBlank() }.joinToString(" ")
                    if (combined.isNotBlank()) structuredName = combined
                }
                "EMAIL" -> if (email.isNullOrBlank() && cleaned.isNotBlank()) email = cleaned
                "TEL" -> if (phone.isNullOrBlank() && cleaned.isNotBlank()) phone = cleaned
                "ORG" -> if (org.isNullOrBlank() && cleaned.isNotBlank()) {
                    org = cleaned.substringBefore(';').trim()
                }
                "TITLE" -> if (title.isNullOrBlank() && cleaned.isNotBlank()) title = cleaned
                "NOTE" -> if (notes.isNullOrBlank() && cleaned.isNotBlank()) notes = cleaned
            }
        }

        val name = fn?.ifBlank { null } ?: structuredName ?: email ?: return null
        return ParsedVCard(
            uid = uid?.ifBlank { null } ?: UUID.randomUUID().toString(),
            displayName = name,
            email = email,
            phone = phone,
            organization = org,
            title = title,
            notes = notes,
        )
    }

    private fun unfoldLines(raw: String): List<String> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = mutableListOf<String>()
        for (line in lines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && out.isNotEmpty()) {
                out[out.lastIndex] = out.last() + line.substring(1)
            } else if (line.isNotEmpty()) {
                out += line
            }
        }
        return out
    }

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(",", "\\,")
        .replace(";", "\\;")

    private fun unescape(text: String): String = text
        .replace("\\n", "\n")
        .replace("\\N", "\n")
        .replace("\\,", ",")
        .replace("\\;", ";")
        .replace("\\\\", "\\")
}
