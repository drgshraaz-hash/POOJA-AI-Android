package com.pooja.ai

import com.pooja.ai.assistant.RequestRouter
import com.pooja.ai.data.repository.AiStreamParser
import com.pooja.ai.data.repository.ConversationTitles
import com.pooja.ai.data.repository.WebSearchParser
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.ui.components.InlineToken
import com.pooja.ai.ui.components.MarkdownBlock
import com.pooja.ai.ui.components.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoProviderTest {

    @Test
    fun autoModeExistsAndIsNotAnApiEndpoint() {
        assertEquals(AiProvider.AUTO, AiProvider.fromName("AUTO"))
        assertTrue(AiProvider.AUTO in AiProvider.values())
        assertFalse(AiProvider.AUTO.isRealProvider)
        assertFalse(AiProvider.AUTO in AiProvider.apiProviders)
        assertTrue(AiProvider.GEMINI in AiProvider.apiProviders)
        assertTrue(AiProvider.DEEPSEEK in AiProvider.apiProviders)
        assertTrue(AiProvider.CUSTOM in AiProvider.apiProviders)
        assertEquals(3, AiProvider.apiProviders.size)
    }
}

class RequestRouterTest {

    @Test
    fun hindiProviderDirectiveRoutesToDeepSeek() {
        val result = RequestRouter.extractProviderDirective(
            "पूजा, DeepSeek से पूछो कि AI कैसे काम करता है।"
        )
        assertEquals(AiProvider.DEEPSEEK, result.provider)
        assertTrue(result.cleanedPrompt.contains("AI कैसे काम करता है"))
        assertFalse(result.cleanedPrompt.contains("पूजा"))
        assertFalse(result.cleanedPrompt.contains("DeepSeek"))
    }

    @Test
    fun hinglishAndEnglishDirectivesAreRecognised() {
        val hinglish = RequestRouter.extractProviderDirective("deepseek se pucho AI kya hai")
        assertEquals(AiProvider.DEEPSEEK, hinglish.provider)
        assertEquals("AI kya hai", hinglish.cleanedPrompt)

        val english = RequestRouter.extractProviderDirective("ask deepseek to explain quantum computing")
        assertEquals(AiProvider.DEEPSEEK, english.provider)
        assertEquals("explain quantum computing", english.cleanedPrompt)

        val gemini = RequestRouter.extractProviderDirective("Gemini से पूछो कि आसमान नीला क्यों है")
        assertEquals(AiProvider.GEMINI, gemini.provider)
        assertTrue(gemini.cleanedPrompt.contains("आसमान नीला क्यों है"))

        val auto = RequestRouter.extractProviderDirective("Auto से पूछो कि आज क्या खबर है")
        assertEquals(AiProvider.AUTO, auto.provider)
        assertTrue(auto.cleanedPrompt.contains("आज क्या खबर है"))
    }

    @Test
    fun ordinaryQuestionsAndPhoneCommandsAreNotProviderDirectives() {
        assertNull(RequestRouter.extractProviderDirective("DeepSeek क्या है?").provider)
        assertNull(RequestRouter.extractProviderDirective("टॉर्च बंद करो").provider)
        assertNull(RequestRouter.extractProviderDirective("Home Minister को कॉल करो").provider)
    }

    @Test
    fun wakeWordIsStrippedForPhoneCommands() {
        val result = RequestRouter.extractProviderDirective("Hey Pooja, टॉर्च बंद करो")
        assertNull(result.provider)
        assertEquals("टॉर्च बंद करो", result.cleanedPrompt)

        assertEquals(
            "Home Minister को कॉल करो",
            RequestRouter.stripWake("सुनो पूजा, Home Minister को कॉल करो")
        )
    }

    @Test
    fun dreamWakeWordIsStrippedAndLegacyStillWorks() {
        val dream = RequestRouter.extractProviderDirective("Hey DREAM, टॉर्च चालू करो")
        assertNull(dream.provider)
        assertEquals("टॉर्च चालू करो", dream.cleanedPrompt)

        assertEquals(
            "Home Minister को कॉल करो",
            RequestRouter.stripWake("सुनो ड्रीम, Home Minister को कॉल करो")
        )
        // Legacy wake prefix remains supported for existing users and tests.
        assertEquals(
            "टॉर्च बंद करो",
            RequestRouter.stripWake("Hey Pooja, टॉर्च बंद करो")
        )
    }
}

class AiStreamParserTest {

    @Test
    fun parsesSseDataLines() {
        assertEquals("{\"a\":1}", AiStreamParser.extractSsePayload("data: {\"a\":1}"))
        assertNull(AiStreamParser.extractSsePayload("data: [DONE]"))
        assertNull(AiStreamParser.extractSsePayload(": keep-alive"))
        assertNull(AiStreamParser.extractSsePayload("event: message"))
    }

    @Test
    fun parsesGeminiChunksAndSkipsThoughtParts() {
        val json = """
            {
              "candidates": [{
                "content": {
                  "parts": [
                    {"text": "hidden", "thought": true},
                    {"text": "नमस्ते "},
                    {"text": "दुनिया"}
                  ]
                }
              }]
            }
        """.trimIndent()
        assertEquals("नमस्ते दुनिया", AiStreamParser.parseGeminiText(json))
        assertNull(AiStreamParser.parseGeminiText("{\"candidates\":[]}"))
        assertNull(AiStreamParser.parseGeminiText("not json"))
    }

    @Test
    fun parsesOpenAiDeltaAndFullMessages() {
        val delta = """{"choices":[{"delta":{"content":"Hello "}}]}"""
        val delta2 = """{"choices":[{"delta":{"content":"world"}}]}"""
        assertEquals("Hello ", AiStreamParser.parseOpenAiText(delta, delta = true))
        assertEquals("world", AiStreamParser.parseOpenAiText(delta2, delta = true))

        val full = """{"choices":[{"message":{"role":"assistant","content":"Full answer"}}]}"""
        assertEquals("Full answer", AiStreamParser.parseOpenAiText(full, delta = false))
        assertEquals(
            "Full answer",
            AiStreamParser.parseFullResponse(AiProvider.DEEPSEEK, full)
        )
        assertNull(AiStreamParser.parseOpenAiText("""{"choices":[{"delta":{}}]}""", true))
    }
}

class WebSearchParserTest {

    @Test
    fun detectsFreshInformationQuestions() {
        assertTrue(WebSearchParser.shouldSearch("आज दिल्ली का मौसम कैसा है?"))
        assertTrue(WebSearchParser.shouldSearch("latest news about ISRO"))
        assertTrue(WebSearchParser.shouldSearch("Bitcoin price today"))
        assertFalse(WebSearchParser.shouldSearch("2 + 2 कितना होता है?"))
        assertFalse(WebSearchParser.shouldSearch("मुझे एक कविता सुनाओ"))
    }

    @Test
    fun parsesBingResultBlocks() {
        val html = """
            <html><body>
            <ol id="b_results">
              <li class="b_algo"><h2><a href="https://example.com/a">Example <strong>Title</strong></a></h2>
                <div class="b_caption"><p>First snippet &amp; details</p></div></li>
              <li class="b_algo b_vtl_deeplinks"><h2><a href="https://example.org/b">Second Result</a></h2>
                <p>Second snippet</p></li>
              <li class="b_ans">Not an organic result</li>
            </ol>
            </body></html>
        """.trimIndent()
        val hits = WebSearchParser.parseBingHtml(html)
        assertEquals(2, hits.size)
        assertEquals("Example Title", hits[0].title)
        assertEquals("https://example.com/a", hits[0].url)
        assertEquals("First snippet & details", hits[0].snippet)
        assertEquals("Second Result", hits[1].title)
        assertEquals("Second snippet", hits[1].snippet)
    }

    @Test
    fun buildsContextWithSources() {
        val context = WebSearchParser.buildContext(
            "मौसम",
            listOf(com.pooja.ai.data.repository.SearchHit("Weather", "https://example.com", "Sunny"))
        )
        assertTrue(context.contains("मौसम"))
        assertTrue(context.contains("Weather"))
        assertTrue(context.contains("https://example.com"))
        assertTrue(context.contains("Sunny"))
        assertEquals("", WebSearchParser.buildContext("x", emptyList()))
    }

    @Test
    fun parsesDuckDuckGoInstantAnswerJson() {
        val json = """
            {
              "Heading": "Test",
              "AbstractText": "An abstract answer",
              "AbstractURL": "https://example.com/abstract",
              "RelatedTopics": [
                {"Text": "Related topic one", "FirstURL": "https://example.com/1"},
                {"Text": "Related topic two", "FirstURL": "https://example.com/2"}
              ]
            }
        """.trimIndent()
        val hits = WebSearchParser.parseDdgInstant(json)
        assertEquals(3, hits.size)
        assertEquals("An abstract answer", hits[0].snippet)
        assertNotNull(hits.firstOrNull { it.snippet == "Related topic one" })
        assertTrue(WebSearchParser.parseDdgInstant("bad json").isEmpty())
    }
}

class MarkdownParserTest {

    @Test
    fun parsesHeadingsListsQuotesAndCodeBlocks() {
        val markdown = """
            # Title

            Intro paragraph
            with two lines.

            - First bullet
            1. Numbered item
            > A quote

            ```kotlin
            val x = 1
            println(x)
            ```
        """.trimIndent()
        val blocks = MarkdownParser.parseBlocks(markdown)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 1 && it.text == "Title" })
        assertTrue(blocks.any { it is MarkdownBlock.Paragraph && it.text.contains("Intro paragraph") })
        assertTrue(blocks.any { it is MarkdownBlock.Bullet && it.text == "First bullet" })
        assertTrue(blocks.any { it is MarkdownBlock.Numbered && it.number == "1" && it.text == "Numbered item" })
        assertTrue(blocks.any { it is MarkdownBlock.Quote && it.text == "A quote" })
        val code = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1\nprintln(x)", code.code)
    }

    @Test
    fun parsesInlineFormatting() {
        val tokens = MarkdownParser.parseInline(
            "Use **bold**, *italic*, `code`, ~~gone~~ and [link](https://example.com)."
        )
        assertTrue(tokens.contains(InlineToken("bold", bold = true)))
        assertTrue(tokens.contains(InlineToken("italic", italic = true)))
        assertTrue(tokens.contains(InlineToken("code", code = true)))
        assertTrue(tokens.contains(InlineToken("gone", strike = true)))
        assertTrue(tokens.contains(InlineToken("link", link = "https://example.com")))
    }

    @Test
    fun plainSpeechRemovesMarkdownSyntax() {
        val speech = MarkdownParser.toPlainSpeech(
            "## Heading\n- **Bold** point\n`code` and [site](https://example.com)\n```js\nlet a = 1;\n```"
        )
        assertFalse(speech.contains("**"))
        assertFalse(speech.contains("```"))
        assertFalse(speech.contains("##"))
        assertFalse(speech.contains("https://example.com"))
        assertTrue(speech.contains("Heading"))
        assertTrue(speech.contains("Bold"))
        assertTrue(speech.contains("site"))
    }
}

class ConversationTitleTest {

    @Test
    fun buildsTitleFromFirstMessage() {
        assertEquals("नई Chat", ConversationTitles.fromPrompt("   "))
        assertEquals("Hello world", ConversationTitles.fromPrompt("Hello world"))
        assertEquals(
            "Image explain karo",
            ConversationTitles.fromPrompt("Image explain karo\n\n[संलग्न: photo.jpg]")
        )
        val long = ConversationTitles.fromPrompt("a".repeat(100))
        assertTrue(long.length <= 42)
        assertTrue(long.endsWith("…"))
    }
}
