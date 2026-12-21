package com.ferrox.studio.ui

import android.graphics.Color as AndroidColor
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin

private sealed class MdBlock {
    data class Prose(val text: String) : MdBlock()
    data class Code(val lang: String, val content: String) : MdBlock()
}

private fun splitMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    val proseBuf = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()

    fun flushProse() {
        val text = proseBuf.toString().trim()
        if (text.isNotEmpty()) out += MdBlock.Prose(text)
        proseBuf.setLength(0)
    }

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushProse()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim().lowercase()
                codeBuf.setLength(0)
            } else {
                out += MdBlock.Code(codeLang, codeBuf.toString().trimEnd('\n'))
                inCode = false
                codeLang = ""
                codeBuf.setLength(0)
            }
        } else if (inCode) {
            codeBuf.append(line).append('\n')
        } else {
            proseBuf.append(line).append('\n')
        }
    }
    if (inCode && codeBuf.isNotEmpty()) {
        out += MdBlock.Code(codeLang, codeBuf.toString().trimEnd('\n'))
    } else {
        flushProse()
    }
    return out
}

@Composable
fun MarkdownMessageView(
    markdown: String,
    onCopyCode: (String) -> Unit,
    onSaveCode: (String, String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onOpenInEditor: (String, String) -> Unit
) {
    val context = LocalContext.current
    val markwon = remember(context) {
        Markwon.builder(context)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(context))
            .usePlugin(TaskListPlugin.create(context))
            .build()
    }
    val blocks = remember(markdown) { splitMarkdownBlocks(markdown) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Prose -> {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth(),
                        factory = { ctx ->
                            TextView(ctx).apply {
                                setTextColor(AndroidColor.parseColor("#F1F5F9"))
                                setLinkTextColor(AndroidColor.parseColor("#22D3EE"))
                                textSize = 14f
                                setLineSpacing(4f, 1.15f)
                                setTextIsSelectable(true)
                                movementMethod = LinkMovementMethod.getInstance()
                            }
                        },
                        update = { tv ->
                            markwon.setMarkdown(tv, block.text)
                        }
                    )
                }
                is MdBlock.Code -> {
                    val isHtml = block.lang in listOf("html", "htm", "svg") ||
                        block.content.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true) ||
                        block.content.trimStart().startsWith("<html", ignoreCase = true)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CanvasBg)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ElevatedBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                block.lang.ifBlank { "codigo" },
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.weight(1f))
                            if (isHtml) {
                                TextButton(onClick = { onPreviewHtml(block.content) }) {
                                    Text("Preview", color = AccentEmerald, fontSize = 11.sp)
                                }
                            }
                            TextButton(onClick = { onOpenInEditor(block.lang, block.content) }) {
                                Text("Editor", color = AccentCyan, fontSize = 11.sp)
                            }
                            TextButton(onClick = { onSaveCode(block.lang, block.content) }) {
                                Text("Salvar", color = TextPrimary, fontSize = 11.sp)
                            }
                            TextButton(onClick = { onCopyCode(block.content) }) {
                                Text("Copiar", color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                        SelectionContainer {
                            Text(
                                block.content,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                                color = TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
