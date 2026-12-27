package dev.gitreel.app.domain

sealed interface SearchIntent {
  data class ExactRepo(val owner: String, val name: String) : SearchIntent
  data class Author(val login: String) : SearchIntent
  data class Topic(val topic: String) : SearchIntent
  data class Language(val language: String) : SearchIntent
  data class Keywords(val query: String) : SearchIntent
}

object SearchIntentParser {
  private val githubUrlRe =
    Regex("""(?:https?://)?github\.com[/:]([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100}?)(?:\.git)?(?:[/#?].*)?$""", RegexOption.IGNORE_CASE)
  private val exactRepoRe = Regex("""^([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100})$""")
  private val authorRe = Regex("""^@([A-Za-z0-9-]{1,39})$""")
  private val topicRe = Regex("""^topic:([A-Za-z0-9._-]{1,50})$""", RegexOption.IGNORE_CASE)
  private val langRe = Regex("""^(?:lang|language):([A-Za-z0-9+#.-]{1,30})$""", RegexOption.IGNORE_CASE)

  fun parse(raw: String): SearchIntent {
    val q = raw.trim()
    githubUrlRe.find(q)?.let { m ->
      return SearchIntent.ExactRepo(m.groupValues[1], m.groupValues[2])
    }
    exactRepoRe.matchEntire(q)?.let { m ->
      return SearchIntent.ExactRepo(m.groupValues[1], m.groupValues[2])
    }
    authorRe.matchEntire(q)?.let { m ->
      return SearchIntent.Author(m.groupValues[1])
    }
    topicRe.matchEntire(q)?.let { m ->
      return SearchIntent.Topic(m.groupValues[1].lowercase())
    }
    langRe.matchEntire(q)?.let { m ->
      return SearchIntent.Language(m.groupValues[1].lowercase())
    }
    return SearchIntent.Keywords(q)
  }
}
