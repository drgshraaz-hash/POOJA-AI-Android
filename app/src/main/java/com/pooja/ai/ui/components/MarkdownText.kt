package com.pooja.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Bullet(val text: String) : MarkdownBlock
    data class Numbered(val number: String, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
}

data class InlineToken(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null
)

/** Lightweight pure Markdown parser covering code blocks, headings, lists and inline marks. */
object MarkdownParser {

    private val FENCE = Regex("^\\s*```(.*)$")
    private val HEADING = Regex("^\\s{0,3}(#{1,6})\\s+(.+?)\\s*#*\\s*$")
    private val BULLET = Regex("^\\s*[-*+]\\s+(.+)$")
    private val NUMBERED = Regex("^\\s*(\\d+)[.)]\\s+(.+)$")
    private val QUOTE = Regex("^\\s*>\\s?(.*)$")
    private val INLINE = Regex(
        "`([^`]+)`|\\[([^\\]]+)\\]\\(([^)]+)\\)|\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|\\*(.+?)\\*|_(.+?)_"
    )

    fun parseBlocks(text: String): List<MarkdownBlock> {
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                val joined = paragraph.joinToString("\n").trim()
                if (joined.isNotBlank()) blocks.add(MarkdownBlock.Paragraph(joined))
                paragraph.clear()
            }
        }

        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val fence = FENCE.find(line)
            if (fence != null) {
                flushParagraph()
                val language = fence.groupValues[1].trim()
                val code = StringBuilder()
                index++
                while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                    if (code.isNotEmpty()) code.append("\n")
                    code.append(lines[index])
                    index++
                }
                if (index < lines.size) index++
                blocks.add(MarkdownBlock.CodeBlock(language, code.toString()))
                continue
            }
            if (line.isBlank()) {
                flushParagraph()
                index++
                continue
            }
            val heading = HEADING.find(line)
            if (heading != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim()))
                index++
                continue
            }
            val bullet = BULLET.find(line)
            if (bullet != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.Bullet(bullet.groupValues[1].trim()))
                index++
                continue
            }
            val numbered = NUMBERED.find(line)
            if (numbered != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.Numbered(numbered.groupValues[1], numbered.groupValues[2].trim()))
                index++
                continue
            }
            val quote = QUOTE.find(line)
            if (quote != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.Quote(quote.groupValues[1].trim()))
                index++
                continue
            }
            paragraph.add(line)
            index++
        }
        flushParagraph()
        return blocks
    }

    fun parseInline(text: String): List<InlineToken> {
        val tokens = mutableListOf<InlineToken>()
        var index = 0
        while (index < text.length) {
            val match = INLINE.find(text, index)
            if (match == null) {
                tokens.add(InlineToken(text.substring(index)))
                break
            }
            if (match.range.first > index) {
                tokens.add(InlineToken(text.substring(index, match.range.first)))
            }
            val g = match.groupValues
            val token = when {
                g[1].isNotEmpty() -> InlineToken(g[1], code = true)
                g[2].isNotEmpty() -> InlineToken(g[2], link = g[3])
                g[4].isNotEmpty() -> InlineToken(g[4], bold = true)
                g[5].isNotEmpty() -> InlineToken(g[5], bold = true)
                g[6].isNotEmpty() -> InlineToken(g[6], strike = true)
                g[7].isNotEmpty() -> InlineToken(g[7], italic = true)
                g[8].isNotEmpty() -> InlineToken(g[8], italic = true)
                else -> InlineToken(match.value)
            }
            tokens.add(token)
            index = match.range.last + 1
        }
        return tokens
    }

    /** Converts Markdown to natural text for Text-to-Speech delivery. */
    fun toPlainSpeech(text: String): String {
        var plain = text
            .replace("```", "\n")
            .replace(Regex("`([^`]*)`")) { it.groupValues[1] }
            .replace(Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)")) { it.groupValues[1] }
            .replace(Regex("\\*\\*(.+?)\\*\\*")) { it.groupValues[1] }
            .replace(Regex("__(.+?)__")) { it.groupValues[1] }
            .replace(Regex("~~(.+?)~~")) { it.groupValues[1] }
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
            .replace(Regex("(?m)^\\s*>\\s?"), "")
            .replace(Regex("\\*"), "")
            .replace(Regex("(?m)^\\s*\\|?\\s*-{3,}.*$"), "")
        plain = plain.replace(Regex("\\n{3,}"), "\n\n")
        return plain.trim()
    }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    val blocks = remember(text) { MarkdownParser.parseBlocks(text) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> InlineMarkdownText(block.text, color)
                is MarkdownBlock.Heading -> {
                    val size = when {
                        block.level <= 1 -> 20.sp
                        block.level == 2 -> 17.sp
                        else -> 15.sp
                    }
                    InlineMarkdownText(
                        text = block.text,
                        color = color,
                        fontSize = size,
                        baseBold = true
                    )
                }
                is MarkdownBlock.Bullet -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(16.dp))
                        InlineMarkdownText(block.text, color, modifier = Modifier.weight(1f))
                    }
                }
                is MarkdownBlock.Numbered -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${block.number}.",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(24.dp)
                        )
                        InlineMarkdownText(block.text, color, modifier = Modifier.weight(1f))
                    }
                }
                is MarkdownBlock.Quote -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("▎", color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        InlineMarkdownText(block.text, color, modifier = Modifier.weight(1f))
                    }
                }
                is MarkdownBlock.CodeBlock -> CodeBlockView(block)
            }
        }
    }
}

@Composable
private fun InlineMarkdownText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 14.sp,
    baseBold: Boolean = false
) {
    val tokens = remember(text) { MarkdownParser.parseInline(text) }
    val primary = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
    val annotated = remember(tokens, color, primary, codeBackground, baseBold) {
        buildAnnotatedString {
            tokens.forEach { token ->
                val style = SpanStyle(
                    color = when {
                        token.code || token.link != null -> primary
                        else -> color
                    },
                    fontWeight = when {
                        token.bold || baseBold -> FontWeight.Bold
                        else -> null
                    },
                    fontStyle = if (token.italic) FontStyle.Italic else null,
                    fontFamily = if (token.code) FontFamily.Monospace else null,
                    background = if (token.code) codeBackground else Color.Unspecified,
                    textDecoration = when {
                        token.strike -> TextDecoration.LineThrough
                        token.link != null -> TextDecoration.Underline
                        else -> null
                    }
                )
                withStyle(style) { append(token.text) }
            }
        }
    }
    SelectionContainer(modifier = modifier) {
        Text(
            text = annotated,
            fontSize = fontSize,
            lineHeight = (fontSize.value * 1.35f).sp
        )
    }
}

@Composable
private fun CodeBlockView(block: MarkdownBlock.CodeBlock) {
    val clipboard = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = block.language.ifBlank { "code" },
                color = MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(block.code)) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Copy code",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = block.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                softWrap = false,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
