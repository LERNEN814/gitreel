package dev.gitreel.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchIntentParserTest {

  @Test
  fun parsesGithubUrlExactRepoAuthorTopicLanguageAndKeywords() {
    assertEquals(
      SearchIntent.ExactRepo("square", "okhttp"),
      SearchIntentParser.parse("https://github.com/square/okhttp/tree/master"),
    )
    assertEquals(
      SearchIntent.ExactRepo("torvalds", "linux"),
      SearchIntentParser.parse("torvalds/linux"),
    )
    assertEquals(
      SearchIntent.Author("jakewharton"),
      SearchIntentParser.parse("@jakewharton"),
    )
    assertEquals(
      SearchIntent.Topic("jetpack-compose"),
      SearchIntentParser.parse("topic:jetpack-compose"),
    )
    assertEquals(
      SearchIntent.Language("rust"),
      SearchIntentParser.parse("lang:rust"),
    )
    assertEquals(
      SearchIntent.Language("kotlin"),
      SearchIntentParser.parse("language:Kotlin"),
    )
    assertEquals(
      SearchIntent.Keywords("android video player"),
      SearchIntentParser.parse("  android video player "),
    )
  }
}
