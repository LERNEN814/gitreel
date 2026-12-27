package dev.gitreel.app.data.remote

import dev.gitreel.app.data.model.ByokConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface MarkdownBlockTranslator {
  suspend fun translateBlocks(blocks: List<String>, config: ByokConfig): Result<List<String>>
}

data class MarkdownSegment(
  val text: String,
  val translatable: Boolean,
)

object MarkdownSegmenter {
  /**
   * Splits markdown into prose segments and fenced code segments.
   * Fenced code blocks (` ``` ` / ` ~~~ `) are marked non-translatable and preserved verbatim.
   */
  fun split(markdown: String): List<MarkdownSegment> {
    val lines = markdown.lines()
    val segments = mutableListOf<MarkdownSegment>()
    val buf = StringBuilder()
    var inFence = false
    var fenceMarker = ""

    fun flush(translatable: Boolean) {
      if (buf.isNotEmpty()) {
        segments.add(MarkdownSegment(buf.toString().trimEnd('\n'), translatable))
        buf.clear()
      }
    }

    for (line in lines) {
      val trimmed = line.trimStart()
      if (!inFence && (trimmed.startsWith("```") || trimmed.startsWith("~~~"))) {
        flush(translatable = true)
        inFence = true
        fenceMarker = trimmed.take(3)
        buf.appendLine(line)
      } else if (inFence && trimmed.startsWith(fenceMarker)) {
        buf.appendLine(line)
        flush(translatable = false)
        inFence = false
        fenceMarker = ""
      } else if (!inFence && trimmed.isEmpty()) {
        flush(translatable = true)
      } else {
        buf.appendLine(line)
      }
    }
    flush(translatable = !inFence)
    return segments
  }

  fun reassemble(segments: List<MarkdownSegment>, translatedProse: List<String>): String {
    var idx = 0
    return segments.joinToString("\n\n") { seg ->
      if (seg.translatable && idx < translatedProse.size) {
        translatedProse[idx++]
      } else {
        seg.text
      }
    }
  }
}

@Serializable
private data class ChatMessage(val role: String, val content: String)

@Serializable
private data class ChatRequest(
  val model: String,
  val temperature: Double = 0.2,
  val messages: List<ChatMessage>,
)

class ByokTranslatorClient(
  private val httpClient: OkHttpClient,
) : MarkdownBlockTranslator {
  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

  override suspend fun translateBlocks(
    blocks: List<String>,
    config: ByokConfig,
  ): Result<List<String>> = withContext(Dispatchers.IO) {
    if (!config.isConfigured) {
      return@withContext Result.failure(IllegalStateException("请先在设置页配置 BYOK 翻译 API Key"))
    }
    if (blocks.isEmpty()) return@withContext Result.success(emptyList())

    runCatching {
      val trimmedBase = config.baseUrl.trimEnd('/')
      val endpoint = if (trimmedBase.endsWith("/chat/completions")) trimmedBase else "$trimmedBase/chat/completions"
      val out = MutableList(blocks.size) { blocks[it] }
      val chunkSize = 12
      for (start in blocks.indices step chunkSize) {
        coroutineContext.ensureActive()
        val end = minOf(start + chunkSize, blocks.size)
        val slice = blocks.subList(start, end)
        val payloadJson = JsonArray(slice.map { JsonPrimitive(it) }).toString()
        val reqObj = ChatRequest(
          model = config.model,
          messages = listOf(
            ChatMessage(
              role = "system",
              content = "Translate each Markdown block in the JSON array into natural Simplified Chinese for developers. " +
                "Preserve Markdown headings, inline code, and URLs. Return ONLY a JSON object {\"blocks\":[...]} with the exact same length.",
            ),
            ChatMessage(role = "user", content = payloadJson),
          ),
        )
        val body = json.encodeToString(ChatRequest.serializer(), reqObj)
          .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
          .url(endpoint)
          .header("Authorization", "Bearer ${config.apiKey}")
          .header("Content-Type", "application/json")
          .post(body)
          .build()

        executeCancellable(req).use { res ->
          if (!res.isSuccessful) throw IOException("翻译接口返回 HTTP ${res.code}")
          val text = res.body?.string().orEmpty()
          val root = json.parseToJsonElement(text).jsonObject
          val content = root["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: throw IOException("翻译返回为空")
          val cleaned = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
          val parsedObj = json.parseToJsonElement(cleaned)
          val translatedList = when (parsedObj) {
            is JsonObject -> parsedObj["blocks"]?.jsonArray?.map { it.jsonPrimitive.content }
            is JsonArray -> parsedObj.map { it.jsonPrimitive.content }
            else -> null
          } ?: throw IOException("无法解析翻译 JSON")
          for (i in slice.indices) {
            if (i < translatedList.size && translatedList[i].isNotBlank()) {
              out[start + i] = translatedList[i]
            }
          }
        }
      }
      out
    }.onFailure { err ->
      if (err is CancellationException) throw err
    }
  }

  private suspend fun executeCancellable(req: Request): Response =
    suspendCancellableCoroutine { cont ->
      val call = httpClient.newCall(req)
      cont.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          if (cont.isActive) {
            cont.resume(response)
          } else {
            response.close()
          }
        }
      })
    }
}
