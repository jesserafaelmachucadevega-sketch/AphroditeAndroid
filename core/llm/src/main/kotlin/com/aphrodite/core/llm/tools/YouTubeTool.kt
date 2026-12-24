package com.aphrodite.core.llm.tools

import com.aphrodite.core.llm.agent.Tool
import com.aphrodite.core.llm.agent.ToolOutcome
import com.aphrodite.core.llm.agent.bounded
import com.aphrodite.core.llm.agent.requireString
import com.aphrodite.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import javax.inject.Inject

/**
 * Fetches a YouTube video's title and caption transcript natively over HTTP.
 *
 * Parity with Odysseus's YouTube transcript context builder without requiring `yt-dlp` or Python.
 */
class YouTubeTranscriptTool @Inject constructor(
    private val httpFactory: HttpClientFactory,
) : Tool {

    override val name = "youtube_transcript"
    override val description = "Fetch the title and spoken transcript/captions of a YouTube video."
    override val whenToUse = "When the user shares a YouTube URL or asks to summarize or quote a YouTube video."

    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("url") {
                put("type", "string")
                put("description", "YouTube video URL or 11-character video ID.")
            }
        }
        put("required", buildJsonArray { add(JsonPrimitive("url")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome = withContext(Dispatchers.IO) {
        val raw = arguments.requireString("url")?.trim()
            ?: return@withContext ToolOutcome.Failure("No YouTube URL provided.", "Pass a \"url\" string.")

        val videoId = extractVideoId(raw)
            ?: return@withContext ToolOutcome.Failure(
                "Could not find a valid YouTube video ID in \"$raw\".",
                "Pass a standard youtube.com/watch?v=... or youtu.be/... link.",
            )

        val watchHtml = fetch("https://www.youtube.com/watch?v=$videoId&hl=en")
            ?: return@withContext ToolOutcome.Failure("Could not reach YouTube for video $videoId.")

        val title = Regex("""<title>(.*?)</title>""", RegexOption.IGNORE_CASE)
            .find(watchHtml)?.groupValues?.get(1)
            ?.replace(" - YouTube", "")
            ?.let(::decodeXml)
            ?.trim()
            ?: "YouTube video $videoId"

        val captionUrl = extractCaptionTrackUrl(watchHtml)
            ?: return@withContext ToolOutcome.Failure(
                "No captions/transcript available for \"$title\" ($videoId).",
                "Let the user know this video has no accessible captions.",
            )

        val xml = fetch(captionUrl)
            ?: return@withContext ToolOutcome.Failure("Failed to download captions for \"$title\".")

        val transcript = parseTranscriptXml(xml)
        if (transcript.isBlank()) {
            return@withContext ToolOutcome.Failure("The caption track for \"$title\" was empty.")
        }

        ToolOutcome.Success(
            buildString {
                appendLine("Title: $title")
                appendLine("URL: https://www.youtube.com/watch?v=$videoId")
                appendLine()
                append(transcript)
            }.trim().bounded(),
        )
    }

    private fun fetch(url: String): String? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
            )
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        httpFactory.standard.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        private val ID_PATTERN = Regex("""^[A-Za-z0-9_-]{11}$""")
        private val URL_PATTERNS = listOf(
            Regex("""(?:youtube\.com/watch\?[^#\s]*v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/embed/)([A-Za-z0-9_-]{11})"""),
        )

        internal fun extractVideoId(input: String): String? {
            val trimmed = input.trim()
            if (ID_PATTERN.matches(trimmed)) return trimmed
            for (pattern in URL_PATTERNS) {
                pattern.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            }
            return null
        }

        internal fun extractCaptionTrackUrl(html: String): String? {
            val marker = "\"captionTracks\":"
            val start = html.indexOf(marker)
            if (start < 0) return null
            val arrayStart = html.indexOf('[', start + marker.length)
            if (arrayStart < 0) return null

            var depth = 0
            var end = -1
            for (i in arrayStart until html.length) {
                when (html[i]) {
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            end = i + 1
                            break
                        }
                    }
                }
            }
            if (end < 0) return null

            val tracks = runCatching {
                JSON.parseToJsonElement(html.substring(arrayStart, end)).jsonArray
            }.getOrNull() ?: return null

            val preferred = tracks.firstOrNull { el ->
                val lang = el.jsonObject["languageCode"]?.jsonPrimitive?.contentOrNull
                lang?.startsWith("en", ignoreCase = true) == true
            } ?: tracks.firstOrNull()

            return preferred?.jsonObject?.get("baseUrl")?.jsonPrimitive?.contentOrNull
                ?.replace("\\u0026", "&")
        }

        internal fun parseTranscriptXml(xml: String): String {
            val textRegex = Regex("""(?is)<text\b[^>]*>(.*?)</text>""")
            return textRegex.findAll(xml)
                .map { decodeXml(it.groupValues[1]).replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
        }

        private fun decodeXml(s: String): String = s
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("\n", " ")
    }
}
