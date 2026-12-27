package dev.gitreel.app.data.local

import dev.gitreel.app.data.model.InvalidShardException
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ShardParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream

class SeedImporterAndTokenTest {

  @Test
  fun parseShard_expandsRelativeAtUrls_andRejectsInvalidSchema() {
    val validShard = """
      {
        "schema_version": 1,
        "channel": "recommend",
        "revision": 2026122713,
        "generated_at": "2026-12-27T13:00:00Z",
        "items": [
          {
            "id": 42,
            "full_name": "acme/demo",
            "owner": "acme",
            "name": "demo",
            "avatar_url": "https://avatars.githubusercontent.com/u/42",
            "stars": 320,
            "forks": 24,
            "language": "Kotlin",
            "license": "MIT",
            "topics": ["android", "compose"],
            "created_at": "2026-12-10T00:00:00Z",
            "pushed_at": "2026-12-26T00:00:00Z",
            "tier": "gem",
            "quality_score": 82.4,
            "velocity_score": 21.3,
            "hook_en": "Fast Compose widget toolkit",
            "hook_zh": "极速 Compose 组件库",
            "summary_en": "Lightweight native Android toolkit.",
            "media": [
              { "type": "gif", "url": "@assets/demo.gif", "kind": "demo", "heavy": false }
            ],
            "accent_rgb": [169, 123, 255],
            "default_branch": "main",
            "channels": ["recommend", "gems", "kotlin"]
          }
        ]
      }
    """.trimIndent()

    val parsed = ShardParser.parseShard(validShard)
    assertEquals(1, parsed.size)
    assertEquals(
      "https://raw.githubusercontent.com/acme/demo/main/assets/demo.gif",
      parsed[0].media[0].url,
    )

    val badSchema = validShard.replace("\"schema_version\": 1", "\"schema_version\": 2")
    var threwBadSchema = false
    try {
      ShardParser.parseShard(badSchema)
    } catch (_: InvalidShardException) {
      threwBadSchema = true
    }
    assertTrue("Expected InvalidShardException for schema_version 2", threwBadSchema)

    val badMedia = validShard.replace("@assets/demo.gif", "javascript:alert(1)")
    var threwBadMedia = false
    try {
      ShardParser.parseShard(badMedia)
    } catch (_: InvalidShardException) {
      threwBadMedia = true
    }
    assertTrue("Expected InvalidShardException for javascript: URL", threwBadMedia)

    val negativeStars = validShard.replace("\"stars\": 320", "\"stars\": -5")
    var threwNegative = false
    try {
      ShardParser.parseShard(negativeStars)
    } catch (_: InvalidShardException) {
      threwNegative = true
    }
    assertTrue("Expected InvalidShardException for negative stars", threwNegative)
  }

  @Test
  fun seedImporter_loadsBundledAssetsOnce_andIsIdempotent() = runTest {
    val stored = mutableListOf<RepoCard>()
    val seedRoot = File("src/main/assets/seed").takeIf { it.exists() }
      ?: File("app/src/main/assets/seed")
    assertTrue("Bundled seed directory must exist at ${seedRoot.absolutePath}", seedRoot.exists())

    val importer = SeedImporter(
      countRepos = { stored.size },
      upsertRepos = { repos -> stored.addAll(repos) },
    )
    val opener: (String) -> InputStream = { relPath ->
      File(seedRoot, relPath).inputStream()
    }

    val firstImport = importer.importIfEmpty(opener)
    assertTrue("Expected >= 100 seeded repos, got $firstImport", firstImport >= 100)
    assertEquals(firstImport, stored.size)

    val secondImport = importer.importIfEmpty(opener)
    assertEquals(0, secondImport)
    assertEquals(firstImport, stored.size)
  }

  @Test
  fun tokenStore_encryptsPayload_andClearsToken() {
    val backing = mutableMapOf<String, String>()
    val xorCipher = object : TokenCipher {
      override fun encrypt(plain: ByteArray): ByteArray = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
      override fun decrypt(cipher: ByteArray): ByteArray = cipher.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }
    val store = KeystoreTokenStore(
      readRaw = { key -> backing[key] },
      writeRaw = { key, value ->
        if (value == null) backing.remove(key) else backing[key] = value
      },
      cipher = xorCipher,
    )

    store.saveToken("gho_secret_token_12345", authMethod = "device_flow")
    val rawStored = backing.values.joinToString("|")
    assertNotEquals("", rawStored)
    assertTrue("Token must never be stored in plaintext", !rawStored.contains("gho_secret_token_12345"))
    assertEquals("gho_secret_token_12345", store.readToken())
    assertEquals("device_flow", store.readAuthMethod())

    store.clear()
    assertNull(store.readToken())
    assertNull(store.readAuthMethod())
  }

  @Test
  fun tokenStore_encryptsByokApiKey_separatelyFromGithubToken() {
    val backing = mutableMapOf<String, String>()
    val xorCipher = object : TokenCipher {
      override fun encrypt(plain: ByteArray): ByteArray = plain.map { (it.toInt() xor 0x3C).toByte() }.toByteArray()
      override fun decrypt(cipher: ByteArray): ByteArray = cipher.map { (it.toInt() xor 0x3C).toByte() }.toByteArray()
    }
    val store = KeystoreTokenStore(
      readRaw = { key -> backing[key] },
      writeRaw = { key, value -> if (value == null) backing.remove(key) else backing[key] = value },
      cipher = xorCipher,
    )

    store.saveByokApiKey("sk-byok-secret-999")
    assertTrue("BYOK key must not be stored in plaintext", backing.values.none { it.contains("sk-byok-secret-999") })
    assertEquals("sk-byok-secret-999", store.readByokApiKey())

    // Clearing GitHub auth must not wipe user's BYOK key
    store.saveToken("gho_abc", "pat")
    store.clear()
    assertNull(store.readToken())
    assertEquals("sk-byok-secret-999", store.readByokApiKey())

    store.saveByokApiKey("")
    assertNull(store.readByokApiKey())
  }

  @Test
  fun shardParser_allowsScopedCdnAtInPath_andRejectsPrivateIpsAndUserinfo() {
    assertEquals(
      "https://cdn.jsdelivr.net/npm/@org/pkg/demo.png",
      ShardParser.expandAndValidateMediaUrl("https://cdn.jsdelivr.net/npm/@org/pkg/demo.png", "acme/demo", "main"),
    )
    for (bad in listOf(
      "https://10.0.0.5/a.png",
      "https://172.16.0.1/a.png",
      "https://192.168.1.9/a.png",
      "https://[::1]/a.png",
      "https://example.com:8443/a.png",
      "https://user:pass@example.com/a.png",
    )) {
      assertNull("Expected null for unsafe url $bad", ShardParser.expandAndValidateMediaUrl(bad, "acme/demo", "main"))
    }
  }
}
