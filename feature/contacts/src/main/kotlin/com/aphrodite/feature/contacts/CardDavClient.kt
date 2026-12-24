package com.aphrodite.feature.contacts

import com.aphrodite.core.database.entity.ContactEntity
import com.aphrodite.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/** One remote vCard object returned by a CardDAV `addressbook-query` REPORT. */
data class RemoteVCardObject(
    val href: String,
    val etag: String?,
    val vcfData: String,
)

/**
 * Direct CardDAV client speaking WebDAV `PROPFIND`, `REPORT addressbook-query`, `PUT`, and `DELETE`.
 */
@Singleton
class CardDavClient @Inject constructor(
    private val httpFactory: HttpClientFactory,
) {
    /** Discovers addressbook collection URLs under [serverUrl]. */
    suspend fun discoverAddressBooks(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverUrl.trim()
            require(base.startsWith("http://") || base.startsWith("https://")) {
                "Server URL must start with http:// or https://"
            }
            val request = Request.Builder()
                .url(base)
                .header("Authorization", Credentials.basic(username, password))
                .header("Depth", "1")
                .header("Content-Type", "application/xml; charset=utf-8")
                .method("PROPFIND", PROPFIND_ADDRESSBOOKS.toRequestBody(XML_MEDIA))
                .build()

            httpFactory.standard.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful && response.code != 207) {
                    error("CardDAV PROPFIND failed (HTTP ${response.code}): ${body.take(160)}")
                }
                parseAddressBooksXml(body, base).ifEmpty { listOf(base) }
            }
        }
    }

    /** Pulls all vCard entries from [addressBookUrl]. */
    suspend fun fetchContacts(
        addressBookUrl: String,
        username: String,
        password: String,
    ): Result<List<RemoteVCardObject>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(addressBookUrl)
                .header("Authorization", Credentials.basic(username, password))
                .header("Depth", "1")
                .header("Content-Type", "application/xml; charset=utf-8")
                .method("REPORT", REPORT_ADDRESSBOOK.toRequestBody(XML_MEDIA))
                .build()

            httpFactory.standard.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful && response.code != 207) {
                    error("CardDAV REPORT failed (HTTP ${response.code}): ${body.take(160)}")
                }
                parseAddressBookReportXml(body, addressBookUrl)
            }
        }
    }

    /** Uploads a local contact to [addressBookUrl] (or its existing [ContactEntity.remoteHref]). */
    suspend fun putContact(
        addressBookUrl: String,
        username: String,
        password: String,
        contact: ContactEntity,
    ): Result<Pair<String, String?>> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = contact.remoteHref?.takeIf { it.isNotBlank() }
                ?: "${addressBookUrl.trimEnd('/')}/${contact.uid}.vcf"
            val vcf = VCardCodec.serialize(contact)
            val request = Request.Builder()
                .url(targetUrl)
                .header("Authorization", Credentials.basic(username, password))
                .header("Content-Type", "text/vcard; charset=utf-8")
                .put(vcf.toRequestBody(VCF_MEDIA))
                .build()

            httpFactory.standard.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("CardDAV PUT failed (HTTP ${response.code}).")
                }
                val etag = response.header("ETag")?.trim('"')
                targetUrl to etag
            }
        }
    }

    /** Deletes a remote contact by its [remoteHref]. */
    suspend fun deleteContact(
        remoteHref: String,
        username: String,
        password: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(remoteHref)
                .header("Authorization", Credentials.basic(username, password))
                .delete()
                .build()
            httpFactory.standard.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    error("CardDAV DELETE failed (HTTP ${response.code}).")
                }
            }
        }
    }

    companion object {
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val VCF_MEDIA = "text/vcard; charset=utf-8".toMediaType()

        private const val PROPFIND_ADDRESSBOOKS = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
  <d:prop>
    <d:resourcetype/>
    <d:displayname/>
  </d:prop>
</d:propfind>"""

        private const val REPORT_ADDRESSBOOK = """<?xml version="1.0" encoding="utf-8"?>
<card:addressbook-query xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
  <d:prop>
    <d:getetag/>
    <card:address-data/>
  </d:prop>
</card:addressbook-query>"""

        private val RESPONSE_REGEX = Regex("(?is)<(?:[a-z0-9_-]+:)?response\\b[^>]*>(.*?)</(?:[a-z0-9_-]+:)?response>")

        internal fun parseAddressBooksXml(xml: String, baseUrl: String): List<String> =
            RESPONSE_REGEX.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val isBook = Regex("(?i)<(?:[a-z0-9_-]+:)?addressbook\\b").containsMatchIn(block)
                if (!isBook) return@mapNotNull null
                val href = extractTag(block, "href") ?: return@mapNotNull null
                resolveHref(baseUrl, href)
            }.toList()

        internal fun parseAddressBookReportXml(xml: String, baseUrl: String): List<RemoteVCardObject> =
            RESPONSE_REGEX.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val href = extractTag(block, "href") ?: return@mapNotNull null
                val data = extractTag(block, "address-data") ?: return@mapNotNull null
                val etag = extractTag(block, "getetag")?.let(::decodeXml)?.trim('"')
                RemoteVCardObject(
                    href = resolveHref(baseUrl, href),
                    etag = etag,
                    vcfData = decodeXml(data),
                )
            }.toList()

        private fun extractTag(block: String, localName: String): String? {
            val regex = Regex(
                "(?is)<(?:[a-z0-9_-]+:)?$localName\\b[^>]*>(.*?)</(?:[a-z0-9_-]+:)?$localName>",
            )
            return regex.find(block)?.groupValues?.get(1)?.trim()
        }

        private fun decodeXml(text: String): String = text
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#13;", "\r")
            .replace("&#10;", "\n")
            .replace("&amp;", "&")

        internal fun resolveHref(baseUrl: String, href: String): String =
            runCatching { URI(baseUrl).resolve(href).toString() }.getOrDefault(href)
    }
}
