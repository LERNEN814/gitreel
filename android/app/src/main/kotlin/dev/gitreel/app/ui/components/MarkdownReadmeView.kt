package dev.gitreel.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.gitreel.app.data.model.ShardParser
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.parser.Parser

internal sealed interface MdSpan {
  data class Plain(val text: String) : MdSpan
  data class Bold(val text: String) : MdSpan
  data class Italic(val text: String) : MdSpan
  data class InlineCode(val text: String) : MdSpan
  data class Link(val text: String, val url: String) : MdSpan
}

internal sealed interface MdBlock {
  data class HeadingBlock(val level: Int, val spans: List<MdSpan>) : MdBlock
  data class ParagraphBlock(val spans: List<MdSpan>) : MdBlock
  data class BlockQuoteBlock(val spans: List<MdSpan>) : MdBlock
  data class ImageBlock(val url: String, val alt: String) : MdBlock
  data class BulletBlock(val items: List<List<MdSpan>>) : MdBlock
  data class CodeBlock(val info: String, val code: String) : MdBlock
}

internal data class ParsedMarkdownDoc(
  val blocks: List<MdBlock>,
  val truncated: Boolean,
  val totalBlocks: Int,
)

private val svgOrBadgeRe = Regex("(shields\\.io|badgen\\.net|badge|\\.svg([?#].*)?\$)", RegexOption.IGNORE_CASE)

private fun resolveReadmeAssetUrl(raw: String, repoFullName: String?, branch: String): String? {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return null
  if (trimmed.startsWith("https://")) return ShardParser.validatePublicHttpsUrl(trimmed)
  if (!repoFullName.isNullOrBlank() && !trimmed.startsWith("http:") && !trimmed.startsWith("data:") && !trimmed.startsWith("javascript:")) {
    val cleanRel = trimmed.removePrefix("./").removePrefix("/")
    return ShardParser.expandAndValidateMediaUrl("@$cleanRel", repoFullName, branch)
  }
  return null
}

internal fun parseCommonMarkDocument(
  markdown: String,
  repoFullName: String? = null,
  defaultBranch: String = "main",
  maxBlocks: Int = 120,
): ParsedMarkdownDoc {
  val doc = Parser.builder().build().parse(markdown)
  val blocks = mutableListOf<MdBlock>()

  fun collectPlainText(node: Node): String {
    val sb = StringBuilder()
    node.accept(object : AbstractVisitor() {
      override fun visit(text: MdText) { sb.append(text.literal) }
      override fun visit(code: Code) { sb.append(code.literal) }
      override fun visit(softLineBreak: SoftLineBreak) { sb.append(' ') }
      override fun visit(hardLineBreak: HardLineBreak) { sb.append('\n') }
    })
    return sb.toString().trim()
  }

  fun collectSpansAndImages(node: Node): Pair<List<MdSpan>, List<MdBlock.ImageBlock>> {
    val spans = mutableListOf<MdSpan>()
    val images = mutableListOf<MdBlock.ImageBlock>()

    fun walk(cur: Node?) {
      var n = cur
      while (n != null) {
        when (n) {
          is MdText -> if (n.literal.isNotEmpty()) spans.add(MdSpan.Plain(n.literal))
          is Code -> if (n.literal.isNotEmpty()) spans.add(MdSpan.InlineCode(n.literal))
          is SoftLineBreak -> spans.add(MdSpan.Plain(" "))
          is HardLineBreak -> spans.add(MdSpan.Plain("\n"))
          is StrongEmphasis -> {
            val t = collectPlainText(n)
            if (t.isNotEmpty()) spans.add(MdSpan.Bold(t))
          }
          is Emphasis -> {
            val t = collectPlainText(n)
            if (t.isNotEmpty()) spans.add(MdSpan.Italic(t))
          }
          is Link -> {
            val label = collectPlainText(n).ifBlank { n.destination.orEmpty() }
            val safeUrl = ShardParser.validatePublicHttpsUrl(n.destination.orEmpty())
            if (safeUrl != null && label.isNotBlank()) {
              spans.add(MdSpan.Link(label, safeUrl))
            } else if (label.isNotBlank()) {
              spans.add(MdSpan.Plain(label))
            }
          }
          is Image -> {
            val resolved = resolveReadmeAssetUrl(n.destination.orEmpty(), repoFullName, defaultBranch)
            if (resolved != null && !svgOrBadgeRe.containsMatchIn(resolved)) {
              images.add(MdBlock.ImageBlock(url = resolved, alt = collectPlainText(n)))
            }
          }
          else -> walk(n.firstChild)
        }
        n = n.next
      }
    }
    walk(node.firstChild)
    return spans to images
  }

  var child = doc.firstChild
  while (child != null) {
    when (child) {
      is Heading -> {
        val (spans, _) = collectSpansAndImages(child)
        if (spans.any { it !is MdSpan.Plain || it.text.isNotBlank() }) {
          blocks.add(MdBlock.HeadingBlock(child.level, spans))
        }
      }
      is Paragraph -> {
        val (spans, images) = collectSpansAndImages(child)
        if (spans.any { it !is MdSpan.Plain || it.text.isNotBlank() }) {
          blocks.add(MdBlock.ParagraphBlock(spans))
        }
        blocks.addAll(images)
      }
      is BlockQuote -> {
        val (spans, _) = collectSpansAndImages(child)
        if (spans.any { it !is MdSpan.Plain || it.text.isNotBlank() }) {
          blocks.add(MdBlock.BlockQuoteBlock(spans))
        }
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
        val items = mutableListOf<List<MdSpan>>()
        var li = child.firstChild
        while (li != null) {
          if (li is ListItem) {
            val (spans, _) = collectSpansAndImages(li)
            if (spans.any { it !is MdSpan.Plain || it.text.isNotBlank() }) {
              items.add(spans)
            }
          }
          li = li.next
        }
        if (items.isNotEmpty()) blocks.add(MdBlock.BulletBlock(items))
      }
    }
    child = child.next
  }

  val truncated = blocks.size > maxBlocks
  return ParsedMarkdownDoc(
    blocks = blocks.take(maxBlocks),
    truncated = truncated,
    totalBlocks = blocks.size,
  )
}

private fun buildSpanString(
  spans: List<MdSpan>,
  accentColor: Color,
  codeBg: Color,
  codeFg: Color,
  onOpenUrl: ((String) -> Unit)?,
): AnnotatedString = buildAnnotatedString {
  for (span in spans) {
    when (span) {
      is MdSpan.Plain -> append(span.text)
      is MdSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
      is MdSpan.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(span.text) }
      is MdSpan.InlineCode -> withStyle(
        SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeFg),
      ) {
        append(" ${span.text} ")
      }
      is MdSpan.Link -> {
        val linkStyle = TextLinkStyles(
          style = SpanStyle(color = accentColor, textDecoration = TextDecoration.Underline),
        )
        val link = LinkAnnotation.Url(
          url = span.url,
          styles = linkStyle,
          linkInteractionListener = if (onOpenUrl != null) {
            { onOpenUrl(span.url) }
          } else null,
        )
        withLink(link) { append(span.text) }
      }
    }
  }
}

@Composable
fun MarkdownReadmeView(
  markdown: String,
  repoFullName: String? = null,
  defaultBranch: String = "main",
  imageLoader: ImageLoader? = null,
  onOpenUrl: ((String) -> Unit)? = null,
  onOpenFullGithub: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  val parsed = remember(markdown, repoFullName, defaultBranch) {
    parseCommonMarkDocument(markdown, repoFullName = repoFullName, defaultBranch = defaultBranch)
  }

  Column(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    for (block in parsed.blocks) {
      when (block) {
        is MdBlock.HeadingBlock -> {
          Spacer(Modifier.height(4.dp))
          val size = when (block.level) {
            1 -> 19.sp
            2 -> 17.sp
            else -> 15.5.sp
          }
          Text(
            text = buildSpanString(block.spans, colors.accent, colors.surfaceElevated, colors.textPrimary, onOpenUrl),
            style = GitReelTypography.hook.copy(fontSize = size, fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
          )
        }
        is MdBlock.ParagraphBlock -> {
          Text(
            text = buildSpanString(block.spans, colors.accent, colors.surfaceElevated, colors.textPrimary, onOpenUrl),
            style = GitReelTypography.summary.copy(lineHeight = 22.sp),
            color = colors.textSecondary,
          )
        }
        is MdBlock.BlockQuoteBlock -> {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Min)
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surfaceElevated.copy(alpha = 0.55f))
              .padding(vertical = 8.dp, horizontal = 10.dp),
          ) {
            Box(
              modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(colors.accent),
            )
            Spacer(Modifier.width(10.dp))
            Text(
              text = buildSpanString(block.spans, colors.accent, colors.surfaceElevated, colors.textPrimary, onOpenUrl),
              style = GitReelTypography.summary.copy(lineHeight = 21.sp),
              color = colors.textSecondary,
              modifier = Modifier.weight(1f),
            )
          }
        }
        is MdBlock.ImageBlock -> {
          if (imageLoader != null) {
            AsyncImage(
              model = block.url,
              imageLoader = imageLoader,
              contentDescription = block.alt.ifBlank { "README image" },
              contentScale = ContentScale.FillWidth,
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp)),
            )
          }
        }
        is MdBlock.BulletBlock -> {
          Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (item in block.items) {
              Row(modifier = Modifier.fillMaxWidth()) {
                Text("•  ", style = GitReelTypography.summary, color = colors.accent)
                Text(
                  text = buildSpanString(item, colors.accent, colors.surfaceElevated, colors.textPrimary, onOpenUrl),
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

    if (parsed.truncated) {
      Spacer(Modifier.height(4.dp))
      OutlinedButton(
        onClick = { onOpenFullGithub?.invoke() },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text("README 较长已截断 · 在 GitHub 查看全文")
      }
    }
  }
}
