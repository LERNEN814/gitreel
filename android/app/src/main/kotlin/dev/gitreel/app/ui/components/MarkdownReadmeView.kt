package dev.gitreel.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text as MdText
import org.commonmark.parser.Parser

private sealed interface MdBlock {
  data class HeadingBlock(val level: Int, val text: String) : MdBlock
  data class ParagraphBlock(val text: String) : MdBlock
  data class BulletBlock(val items: List<String>) : MdBlock
  data class CodeBlock(val info: String, val code: String) : MdBlock
}

private fun parseCommonMarkBlocks(markdown: String): List<MdBlock> {
  val doc = Parser.builder().build().parse(markdown)
  val blocks = mutableListOf<MdBlock>()

  fun collectInlineText(node: Node): String {
    val sb = StringBuilder()
    node.accept(object : AbstractVisitor() {
      override fun visit(text: MdText) { sb.append(text.literal) }
      override fun visit(code: Code) { sb.append('`').append(code.literal).append('`') }
      override fun visit(softLineBreak: SoftLineBreak) { sb.append(' ') }
    })
    return sb.toString().replace(Regex("\\s+"), " ").trim()
  }

  var child = doc.firstChild
  while (child != null) {
    when (child) {
      is Heading -> {
        val t = collectInlineText(child)
        if (t.isNotBlank()) blocks.add(MdBlock.HeadingBlock(child.level, t))
      }
      is Paragraph -> {
        val t = collectInlineText(child)
        if (t.isNotBlank()) blocks.add(MdBlock.ParagraphBlock(t))
      }
      is FencedCodeBlock -> {
        val code = child.literal?.trimEnd() ?: ""
        if (code.isNotBlank()) blocks.add(MdBlock.CodeBlock(child.info.orEmpty(), code))
      }
      is IndentedCodeBlock -> {
        val code = child.literal?.trimEnd() ?: ""
        if (code.isNotBlank()) blocks.add(MdBlock.CodeBlock("", code))
      }
      is BulletList, is OrderedList -> {
        val items = mutableListOf<String>()
        var li = child.firstChild
        while (li != null) {
          if (li is ListItem) {
            val t = collectInlineText(li)
            if (t.isNotBlank()) items.add(t)
          }
          li = li.next
        }
        if (items.isNotEmpty()) blocks.add(MdBlock.BulletBlock(items))
      }
    }
    child = child.next
  }
  return blocks.take(120)
}

@Composable
fun MarkdownReadmeView(
  markdown: String,
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  val blocks = remember(markdown) { parseCommonMarkBlocks(markdown) }

  Column(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    for (block in blocks) {
      when (block) {
        is MdBlock.HeadingBlock -> {
          Spacer(Modifier.height(4.dp))
          val size = when (block.level) {
            1 -> 19.sp
            2 -> 17.sp
            else -> 15.5.sp
          }
          Text(
            text = block.text,
            style = GitReelTypography.hook.copy(fontSize = size, fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
          )
        }
        is MdBlock.ParagraphBlock -> {
          Text(
            text = block.text,
            style = GitReelTypography.summary.copy(lineHeight = 22.sp),
            color = colors.textSecondary,
          )
        }
        is MdBlock.BulletBlock -> {
          Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (item in block.items) {
              Row(modifier = Modifier.fillMaxWidth()) {
                Text("•  ", style = GitReelTypography.summary, color = colors.accent)
                Text(
                  text = item,
                  style = GitReelTypography.summary.copy(lineHeight = 21.sp),
                  color = colors.textSecondary,
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        }
        is MdBlock.CodeBlock -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(colors.canvas)
              .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
              .horizontalScroll(rememberScrollState())
              .padding(12.dp),
          ) {
            Text(
              text = block.code,
              style = GitReelTypography.code,
              color = colors.textPrimary,
            )
          }
        }
      }
    }
  }
}
