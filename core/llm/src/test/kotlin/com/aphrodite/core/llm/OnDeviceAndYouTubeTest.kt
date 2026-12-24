package com.aphrodite.core.llm

import com.aphrodite.core.llm.model.LlmMessage
import com.aphrodite.core.llm.model.LlmRole
import com.aphrodite.core.llm.ondevice.OnDeviceLlmService
import com.aphrodite.core.llm.tools.YouTubeTranscriptTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceAndYouTubeTest {

    @Test
    fun formatsMultiTurnChatMlPrompt() {
        val prompt = OnDeviceLlmService.formatChatPrompt(
            listOf(
                LlmMessage(role = LlmRole.System, content = "You are concise."),
                LlmMessage(role = LlmRole.User, content = "Hi"),
                LlmMessage(role = LlmRole.Assistant, content = "Hello!"),
                LlmMessage(role = LlmRole.User, content = "What is 2+2?"),
            ),
        )
        assertTrue(prompt.contains("<|im_start|>system\nYou are concise.\n<|im_end|>"))
        assertTrue(prompt.contains("<|im_start|>user\nWhat is 2+2?\n<|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun extractsYouTubeVideoIdsAcrossUrlFormats() {
        assertEquals("dQw4w9WgXcQ", YouTubeTranscriptTool.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", YouTubeTranscriptTool.extractVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeTranscriptTool.extractVideoId("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeTranscriptTool.extractVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeTranscriptTool.extractVideoId("dQw4w9WgXcQ"))
        assertNull(YouTubeTranscriptTool.extractVideoId("https://example.com/not-youtube"))
    }

    @Test
    fun extractsCaptionTrackAndParsesTranscriptXml() {
        val html = """
            var ytInitialPlayerResponse = {"captions":{"playerCaptionsTracklistRenderer":{
            "captionTracks":[{"baseUrl":"https://www.youtube.com/api/timedtext?v=abc\u0026lang=en","languageCode":"en"}]
            }}};
        """.trimIndent()
        val url = YouTubeTranscriptTool.extractCaptionTrackUrl(html)
        assertEquals("https://www.youtube.com/api/timedtext?v=abc&lang=en", url)

        val xml = """<transcript><text start="0" dur="2">Hello &amp; welcome</text><text start="2" dur="2">to &#39;Aphrodite&#39;.</text></transcript>"""
        assertEquals("Hello & welcome to 'Aphrodite'.", YouTubeTranscriptTool.parseTranscriptXml(xml))
    }
}
