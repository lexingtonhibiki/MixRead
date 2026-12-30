package io.mixread.app.data.ai

import io.mixread.app.data.prefs.MixReadKeyValueEditor
import io.mixread.app.data.prefs.MixReadKeyValueStore
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class MixReadAiGatewayTest {

    @Before
    fun setUp() {
        MixReadAiGateway.clearCache()
    }

    @After
    fun tearDown() {
        MixReadAiGateway.clearCache()
    }

    private fun openAiResponseJson(content: String): String = buildJsonObject {
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put(
                            "message",
                            buildJsonObject {
                                put("role", "assistant")
                                put("content", content)
                            },
                        )
                    },
                )
            },
        )
    }.toString()

    private fun geminiResponseJson(content: String): String = buildJsonObject {
        put(
            "candidates",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonObject {
                                put(
                                    "parts",
                                    buildJsonArray {
                                        add(buildJsonObject { put("text", content) })
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
    }.toString()

    @Test
    fun piiRedactionMasksEmailsPhonesCardsAndApiKeysBeforeRemoteTransport() = runTest {
        val email = "reader.alice@example.com"
        val cnPhone = "13812345678"
        val usPhone = "+1 (415) 555-0199"
        val card = "4532-0151-1283-0366"
        val secretKey = "sk-proj-secretTokenValue987654"
        val sentence = "联系 $email，电话 $cnPhone 或 $usPhone，卡号 $card，密钥 $secretKey，处理 ephemeral 事务。"

        val providers = listOf(
            MixReadPrefs.AI_PROVIDER_OPENAI,
            MixReadPrefs.AI_PROVIDER_DEEPSEEK,
            MixReadPrefs.AI_PROVIDER_GEMINI,
        )

        for (provider in providers) {
            MixReadAiGateway.clearCache()
            val captured = ArrayList<AiHttpRequest>()
            val transport = object : AiHttpTransport {
                override fun execute(request: AiHttpRequest): AiHttpResponse {
                    captured.add(request)
                    val explainJson = buildJsonObject {
                        put("contextMeaning", "在此处指短暂的事务（涉及 [[MIXREAD_PII_0]] 与 [[MIXREAD_PII_1]]）")
                        put("nuance", "带有书面克制感")
                        put("etymology", "epi + hemera，意为仅存一日")
                    }.toString()
                    val body = if (provider == MixReadPrefs.AI_PROVIDER_GEMINI) {
                        geminiResponseJson(explainJson)
                    } else {
                        openAiResponseJson(explainJson)
                    }
                    return AiHttpResponse(code = 200, body = body)
                }
            }

            val prefs = MixReadPrefsState(
                aiEnabled = true,
                aiProvider = provider,
                aiApiKey = "test-byok-key-$provider",
            )

            val result = MixReadAiGateway.explainWordInContext(
                word = "ephemeral",
                source = "短暂",
                sentence = sentence,
                prefs = prefs,
                transport = transport,
            )

            assertTrue("Expected success for provider=$provider, got $result", result.isSuccess)
            assertEquals(1, captured.size)
            val sent = captured.single()
            val outboundBody = sent.body.orEmpty()

            // Zero raw PII may cross the transport boundary.
            for (pii in listOf(email, cnPhone, usPhone, card, secretKey)) {
                assertFalse("Provider $provider leaked PII '$pii' in body", pii in outboundBody)
            }
            assertTrue("Expected MIXREAD_PII placeholder in body for $provider", "[[MIXREAD_PII_" in outboundBody)

            if (provider == MixReadPrefs.AI_PROVIDER_GEMINI) {
                assertTrue("Gemini must call :generateContent", ":generateContent" in sent.url)
                assertFalse("Gemini API key must stay in header, not URL", "test-byok-key" in sent.url)
                assertEquals("test-byok-key-$provider", sent.headers["x-goog-api-key"])
            } else {
                assertTrue("OpenAI-compatible must call /chat/completions", sent.url.endsWith("/chat/completions"))
                assertEquals("Bearer test-byok-key-$provider", sent.headers["Authorization"])
            }

            val explain = result.getOrThrow()
            assertFalse(explain.fromCache)
            assertEquals(5, explain.redactedCount)
            assertTrue(
                "Local placeholder restoration must restore PII locally",
                email in explain.contextMeaning,
            )
            assertEquals("带有书面克制感", explain.nuance)
            assertEquals("epi + hemera，意为仅存一日", explain.etymology)
        }
    }

    @Test
    fun isLoopbackUrlAcceptsStrictLoopbackAndRejectsSpoofedOrLanHosts() {
        assertTrue(MixReadAiGateway.isLoopbackUrl("http://localhost:11434/v1"))
        assertTrue(MixReadAiGateway.isLoopbackUrl("https://LOCALHOST:8443/v1"))
        assertTrue(MixReadAiGateway.isLoopbackUrl("http://127.0.0.1:11434/v1"))
        assertTrue(MixReadAiGateway.isLoopbackUrl("https://127.0.0.1:443"))
        assertTrue(MixReadAiGateway.isLoopbackUrl("http://[::1]:11434/v1"))

        assertFalse(MixReadAiGateway.isLoopbackUrl("https://127.0.0.1.evil.com"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("https://127.0.0.1.evil.com/v1"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("http://localhost.evil.com:11434"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("http://192.168.1.5:11434"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("http://10.0.0.8:11434/v1"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("http://127.0.0.1@evil.com/v1"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("ftp://127.0.0.1:11434/v1"))
        assertFalse(MixReadAiGateway.isLoopbackUrl("file://localhost/etc/passwd"))
        assertFalse(MixReadAiGateway.isLoopbackUrl(""))
        assertFalse(MixReadAiGateway.isLoopbackUrl("not a url"))
    }

    @Test
    fun ollamaLoopbackWorksWithoutApiKeyAndNonLoopbackOllamaStillRedactsPii() = runTest {
        val localPrefs = MixReadPrefsState(
            aiEnabled = true,
            aiProvider = MixReadPrefs.AI_PROVIDER_OLLAMA,
            aiBaseUrl = "http://127.0.0.1:11434",
            aiApiKey = "",
        )
        assertTrue(MixReadAiGateway.isConfigured(localPrefs))

        var localSentBody = ""
        var localSentUrl = ""
        val localTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                localSentUrl = request.url
                localSentBody = request.body.orEmpty()
                return AiHttpResponse(
                    code = 200,
                    body = openAiResponseJson("""{"contextMeaning":"本地释义","nuance":"平实","etymology":"词根"}"""),
                )
            }
        }

        val localRes = MixReadAiGateway.explainWordInContext(
            word = "lucid",
            source = "清晰",
            sentence = "发给 local@example.com 的清晰说明。",
            prefs = localPrefs,
            transport = localTransport,
        )
        assertTrue(localRes.isSuccess)
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", localSentUrl)
        assertTrue("Loopback Ollama skips PII redaction", "local@example.com" in localSentBody)
        assertEquals(0, localRes.getOrThrow().redactedCount)

        // Non-loopback Ollama endpoint MUST still enforce PII redaction (AiGatewaySafety Theorem 1).
        MixReadAiGateway.clearCache()
        val lanPrefs = localPrefs.copy(aiBaseUrl = "http://192.168.1.5:11434/v1")
        var lanSentBody = ""
        val lanTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                lanSentBody = request.body.orEmpty()
                return AiHttpResponse(
                    code = 200,
                    body = openAiResponseJson("""{"contextMeaning":"局域网释义","nuance":"","etymology":""}"""),
                )
            }
        }

        val lanRes = MixReadAiGateway.explainWordInContext(
            word = "lucid",
            source = "清晰",
            sentence = "发给 lan@example.com 的清晰说明。",
            prefs = lanPrefs,
            transport = lanTransport,
        )
        assertTrue(lanRes.isSuccess)
        assertFalse("Non-loopback endpoint must redact PII", "lan@example.com" in lanSentBody)
        assertEquals(1, lanRes.getOrThrow().redactedCount)
    }

    @Test
    fun boundedLruCacheNeverExceedsMaxEntriesAndServesOfflineCacheHits() = runTest {
        var calls = 0
        val transport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                calls++
                return AiHttpResponse(
                    code = 200,
                    body = openAiResponseJson(
                        """{"contextMeaning":"meaning-$calls","nuance":"n-$calls","etymology":"e-$calls"}""",
                    ),
                )
            }
        }
        val prefs = MixReadPrefsState(
            aiEnabled = true,
            aiProvider = MixReadPrefs.AI_PROVIDER_OPENAI,
            aiApiKey = "sk-test-valid-key-123456",
            aiModel = "gpt-4o-mini",
        )

        // Insert 150 distinct entries (> MAX_CACHE_ENTRIES = 128).
        val total = MixReadAiGateway.MAX_CACHE_ENTRIES + 22
        for (i in 0 until total) {
            val res = MixReadAiGateway.explainWordInContext(
                word = "word_$i",
                source = "词_$i",
                sentence = "原句内容_$i",
                prefs = prefs,
                transport = transport,
            )
            assertTrue(res.isSuccess)
            assertFalse(res.getOrThrow().fromCache)
            assertTrue(
                "Cache size ${MixReadAiGateway.cacheSize()} exceeded ${MixReadAiGateway.MAX_CACHE_ENTRIES}",
                MixReadAiGateway.cacheSize() <= MixReadAiGateway.MAX_CACHE_ENTRIES,
            )
        }
        assertEquals(MixReadAiGateway.MAX_CACHE_ENTRIES, MixReadAiGateway.cacheSize())
        assertEquals(total, calls)

        // Repeat query for most recent entry MUST hit cache even when transport is offline/failing.
        val failingTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                throw IOException("Network offline")
            }
        }
        val lastIdx = total - 1
        val cachedRes = MixReadAiGateway.explainWordInContext(
            word = "word_$lastIdx",
            source = "词_$lastIdx",
            sentence = "原句内容_$lastIdx",
            prefs = prefs,
            transport = failingTransport,
        )
        assertTrue(cachedRes.isSuccess)
        assertTrue(cachedRes.getOrThrow().fromCache)
        assertEquals("meaning-$total", cachedRes.getOrThrow().contextMeaning)

        // Oldest unaccessed entry (word_0) was evicted by bounded LRU policy.
        val evictedRes = MixReadAiGateway.explainWordInContext(
            word = "word_0",
            source = "词_0",
            sentence = "原句内容_0",
            prefs = prefs,
            transport = failingTransport,
        )
        assertTrue("Evicted LRU entry should miss cache and fall back offline", evictedRes.isFailure)
    }

    @Test
    fun offlineFallbackNeverThrowsOnUnconfiguredHttp500OrTransportFailure() = runTest {
        var transportCalled = false
        val trackingTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                transportCalled = true
                return AiHttpResponse(code = 200, body = "{}")
            }
        }

        // Default prefs: disabled & empty -> zero network calls.
        val defaultPrefs = MixReadPrefsState()
        assertFalse(MixReadAiGateway.isConfigured(defaultPrefs))
        val unconfiguredRes = MixReadAiGateway.explainWordInContext(
            word = "serene",
            source = "宁静",
            sentence = "湖面十分宁静。",
            prefs = defaultPrefs,
            transport = trackingTransport,
        )
        assertTrue(unconfiguredRes.isFailure)
        assertFalse("Disabled AI must never invoke transport", transportCalled)

        // Remote provider enabled without API key -> still unconfigured.
        val missingKeyPrefs = MixReadPrefsState(
            aiEnabled = true,
            aiProvider = MixReadPrefs.AI_PROVIDER_OPENAI,
            aiApiKey = "   ",
        )
        assertFalse(MixReadAiGateway.isConfigured(missingKeyPrefs))
        val missingKeyRes = MixReadAiGateway.explainWordInContext(
            word = "serene",
            source = "宁静",
            sentence = "湖面十分宁静。",
            prefs = missingKeyPrefs,
            transport = trackingTransport,
        )
        assertTrue(missingKeyRes.isFailure)
        assertFalse("Missing API key must never invoke transport", transportCalled)

        // HTTP 500 -> clean Result.failure.
        val activePrefs = MixReadPrefsState(
            aiEnabled = true,
            aiProvider = MixReadPrefs.AI_PROVIDER_DEEPSEEK,
            aiApiKey = "sk-deepseek-secret-999999",
        )
        val http500Transport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse =
                AiHttpResponse(code = 500, body = """{"error":"internal server error"}""")
        }
        val res500 = MixReadAiGateway.explainWordInContext(
            word = "serene",
            source = "宁静",
            sentence = "湖面十分宁静。",
            prefs = activePrefs,
            transport = http500Transport,
        )
        assertTrue(res500.isFailure)
        assertTrue(res500.exceptionOrNull()?.message?.contains("500") == true)

        // Transport exception -> clean Result.failure and never leaks API key.
        val throwingTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse {
                throw IOException("timeout using ${activePrefs.aiApiKey}")
            }
        }
        val resErr = MixReadAiGateway.explainWordInContext(
            word = "serene",
            source = "宁静",
            sentence = "湖面十分宁静。",
            prefs = activePrefs,
            transport = throwingTransport,
        )
        assertTrue(resErr.isFailure)
        val errMsg = resErr.exceptionOrNull()?.message.orEmpty()
        assertFalse("Error message must never leak API key", activePrefs.aiApiKey in errMsg)
    }

    @Test
    fun parsesStructuredJsonFencedJsonAndGracefulPlainTextFallback() = runTest {
        val prefs = MixReadPrefsState(
            aiEnabled = true,
            aiProvider = MixReadPrefs.AI_PROVIDER_OPENAI,
            aiApiKey = "sk-parse-test-12345678",
        )

        // 1. Clean JSON
        val structuredTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse = AiHttpResponse(
                code = 200,
                body = openAiResponseJson(
                    """{"contextMeaning":"克制而冷静","nuance":"偏书面","etymology":"拉丁词根 temperare"}""",
                ),
            )
        }
        val structured = MixReadAiGateway.explainWordInContext(
            word = "temperate",
            source = "克制",
            sentence = "他的语气温和而克制。",
            prefs = prefs,
            transport = structuredTransport,
        ).getOrThrow()
        assertEquals("克制而冷静", structured.contextMeaning)
        assertEquals("偏书面", structured.nuance)
        assertEquals("拉丁词根 temperare", structured.etymology)

        // 2. Markdown fenced JSON
        val fencedTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse = AiHttpResponse(
                code = 200,
                body = openAiResponseJson(
                    "```json\n{\"contextMeaning\":\"突然顿悟\",\"nuance\":\"轻快\",\"etymology\":\"epi + phainein\"}\n```",
                ),
            )
        }
        val fenced = MixReadAiGateway.explainWordInContext(
            word = "epiphany",
            source = "顿悟",
            sentence = "那一刻他有了顿悟。",
            prefs = prefs,
            transport = fencedTransport,
        ).getOrThrow()
        assertEquals("突然顿悟", fenced.contextMeaning)
        assertEquals("轻快", fenced.nuance)
        assertEquals("epi + phainein", fenced.etymology)

        // 3. Plain-text fallback
        val plainTransport = object : AiHttpTransport {
            override fun execute(request: AiHttpRequest): AiHttpResponse = AiHttpResponse(
                code = 200,
                body = openAiResponseJson("  在这个句子里表示幽深而安静的氛围。  "),
            )
        }
        val plain = MixReadAiGateway.explainWordInContext(
            word = "tranquil",
            source = "幽静",
            sentence = "山谷一片幽静。",
            prefs = prefs,
            transport = plainTransport,
        ).getOrThrow()
        assertEquals("在这个句子里表示幽深而安静的氛围。", plain.contextMeaning)
        assertEquals("", plain.nuance)
        assertEquals("", plain.etymology)
    }

    @Test
    fun aiPrefsDefaultsAreOfflineAndPersistWithoutLeakingApiKeyInToString() {
        val backing = linkedMapOf<String, Any>()
        val store = object : MixReadKeyValueStore {
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
                backing[key] as? Boolean ?: defaultValue

            override fun getInt(key: String, defaultValue: Int): Int =
                backing[key] as? Int ?: defaultValue

            override fun getFloat(key: String, defaultValue: Float): Float =
                backing[key] as? Float ?: defaultValue

            override fun getString(key: String, defaultValue: String): String =
                backing[key] as? String ?: defaultValue

            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String, defaultValue: Set<String>): Set<String> =
                (backing[key] as? Set<String>)?.toSet() ?: defaultValue

            override fun edit(block: MixReadKeyValueEditor.() -> Unit) {
                object : MixReadKeyValueEditor {
                    override fun putBoolean(key: String, value: Boolean) { backing[key] = value }
                    override fun putInt(key: String, value: Int) { backing[key] = value }
                    override fun putFloat(key: String, value: Float) { backing[key] = value }
                    override fun putString(key: String, value: String) { backing[key] = value }
                    override fun putStringSet(key: String, value: Set<String>) { backing[key] = value.toSet() }
                    override fun remove(key: String) { backing.remove(key) }
                    override fun clear() { backing.clear() }
                }.block()
            }
        }

        val prefs = MixReadPrefs(store)
        assertFalse(prefs.aiEnabled)
        assertEquals("openai", prefs.aiProvider)
        assertEquals("", prefs.aiBaseUrl)
        assertEquals("", prefs.aiApiKey)
        assertEquals("", prefs.aiModel)

        prefs.aiEnabled = true
        prefs.aiProvider = "GEMINI"
        prefs.aiBaseUrl = "https://generativelanguage.googleapis.com/v1beta/"
        prefs.aiApiKey = "AIzaSySecretKeyDoNotLog12345"
        prefs.aiModel = "gemini-2.0-flash"

        val reloaded = MixReadPrefs(store)
        assertTrue(reloaded.aiEnabled)
        assertEquals("gemini", reloaded.aiProvider)
        assertEquals("https://generativelanguage.googleapis.com/v1beta", reloaded.aiBaseUrl)
        assertEquals("AIzaSySecretKeyDoNotLog12345", reloaded.aiApiKey)
        assertEquals("gemini-2.0-flash", reloaded.aiModel)
        assertFalse("toString() must mask aiApiKey", "AIzaSySecretKeyDoNotLog12345" in reloaded.current.toString())
    }
}
