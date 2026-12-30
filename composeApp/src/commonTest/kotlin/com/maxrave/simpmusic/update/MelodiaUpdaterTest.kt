package com.maxrave.simpmusic.update

import com.maxrave.common.MelodiaLinks
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
private class FakeHttpEngine(
    private val handler: (HttpRequestData) -> Pair<HttpStatusCode, String>,
) : HttpClientEngineBase("fake-melodia-engine") {
    override val config: HttpClientEngineConfig = HttpClientEngineConfig()
    override val dispatcher: CoroutineDispatcher = Dispatchers.Default

    @OptIn(io.ktor.utils.io.InternalAPI::class)
    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val (status, body) = handler(data)
        val bytes = body.encodeToByteArray()
        return HttpResponseData(
            statusCode = status,
            requestTime = GMTDate(),
            headers =
                Headers.build {
                    append(HttpHeaders.ContentType, "application/json")
                    append(HttpHeaders.ContentLength, bytes.size.toString())
                },
            version = HttpProtocolVersion.HTTP_1_1,
            body = ByteReadChannel(bytes),
            callContext = data.executionContext,
        )
    }
}

class MelodiaUpdaterTest {
    @Test
    fun versionComparisonHandlesPrefixesPreReleasesAndSegmentLengths() {
        assertTrue(MelodiaVersionComparator.isNewer("v2.9.0", "2.8.0"))
        assertTrue(MelodiaVersionComparator.isNewer("2.8.1", "2.8"))
        assertTrue(MelodiaVersionComparator.isNewer("3.0", "2.9.9"))
        assertTrue(MelodiaVersionComparator.isNewer("2.8.0", "2.8.0-rc1"))

        assertFalse(MelodiaVersionComparator.isNewer("v2.8.0", "2.8.0"))
        assertFalse(MelodiaVersionComparator.isNewer("2.7.9", "2.8.0"))
        assertFalse(MelodiaVersionComparator.isNewer("2.8.0-beta1", "2.8.0"))
        assertFalse(MelodiaVersionComparator.isNewer("invalid", "2.8.0"))
    }

    @Test
    fun sourceRejectsUnapprovedHostsAndNonHttps() =
        runBlocking {
            var requested = false
            val client =
                HttpClient(
                    FakeHttpEngine {
                        requested = true
                        HttpStatusCode.OK to "{}"
                    },
                )
            val badHttp = MelodiaGitHubUpdateSource(client, apiUrl = "http://api.github.com/repos/Mudassir-dev12/melodia/releases/latest")
            val badHost = MelodiaGitHubUpdateSource(client, apiUrl = "https://unapproved.example/releases/latest")

            assertTrue(badHttp.fetchLatestRelease().isFailure)
            assertTrue(badHost.fetchLatestRelease().isFailure)
            assertFalse(requested, "Unapproved update URLs must be rejected before any network call")
        }

    @Test
    fun sourceRejectsMalformedAndOversizedResponses() =
        runBlocking {
            val dummyClient = HttpClient(FakeHttpEngine { HttpStatusCode.OK to "{}" })
            val hugeBody = "x".repeat(MelodiaGitHubUpdateSource.MAX_RESPONSE_BYTES + 1024)

            val malformedSource = MelodiaGitHubUpdateSource(dummyClient, customFetcher = { 200 to "{not-json" })
            val hugeSource = MelodiaGitHubUpdateSource(dummyClient, customFetcher = { 200 to hugeBody })
            val errorSource = MelodiaGitHubUpdateSource(dummyClient, customFetcher = { 404 to "{}" })

            assertTrue(malformedSource.fetchLatestRelease().isFailure)
            assertTrue(hugeSource.fetchLatestRelease().isFailure)
            assertTrue(errorSource.fetchLatestRelease().isFailure)
        }

    @Test
    fun sourceParsesGitHubReleaseStripsHtmlLinksAndIgnoresPrerelease() =
        runBlocking {
            val contactedHosts = mutableListOf<String>()
            val dummyClient = HttpClient(FakeHttpEngine { HttpStatusCode.OK to "{}" })
            val source =
                MelodiaGitHubUpdateSource(
                    dummyClient,
                    customFetcher = { url ->
                        contactedHosts.add(Url(url).host)
                        200 to
                            """
                            {
                              "tag_name": "v2.9.0",
                              "published_at": "2026-12-20T10:00:00Z",
                              "prerelease": false,
                              "draft": false,
                              "html_url": "https://github.com/Mudassir-dev12/melodia/releases/tag/v2.9.0",
                              "body": "<p>Fixed playback</p> See [notes](https://evil.example/a) https://spam.example/spam",
                              "assets": [
                                {
                                  "name": "melodia.apk",
                                  "browser_download_url": "https://objects.githubusercontent.com/melodia/melodia.apk"
                                }
                              ]
                            }
                            """.trimIndent()
                    },
                )

            val result = source.fetchLatestRelease().getOrThrow()!!
            assertEquals("v2.9.0", result.versionTag)
            assertEquals("2026-12-20", result.publishedAt)
            assertEquals("https://objects.githubusercontent.com/melodia/melodia.apk", result.downloadUrl)
            assertFalse(result.releaseNotesPlainText.contains("<p>"))
            assertFalse(result.releaseNotesPlainText.contains("https://"))
            assertTrue(contactedHosts.all { it in MelodiaLinks.ALLOWED_UPDATE_HOSTS })

            val preReleaseSource =
                MelodiaGitHubUpdateSource(
                    dummyClient,
                    customFetcher = {
                        200 to """{"tag_name":"v3.0.0-beta1","prerelease":true,"draft":false}"""
                    },
                )
            assertNull(preReleaseSource.fetchLatestRelease().getOrThrow())
        }

    @Test
    fun managerEnforces24hThrottleSkipVersionAndSettingAndHandlesErrorsCalmly(): Unit =
        runBlocking {
            var nowMs = 1_000_000L
            var fetchCount = 0
            val source =
                object : UpdateSource {
                    override suspend fun fetchLatestRelease(): Result<MelodiaReleaseInfo?> {
                        fetchCount++
                        return Result.success(
                            MelodiaReleaseInfo(
                                versionTag = "v2.9.0",
                                publishedAt = "2026-12-20",
                                releaseNotesPlainText = "Bug fixes",
                                downloadUrl = "https://github.com/Mudassir-dev12/melodia/releases/latest",
                            ),
                        )
                    }
                }
            val manager = MelodiaUpdateManager(source, currentVersionProvider = { "2.8.0" }, clockMillis = { nowMs })

            assertIs<UpdateCheckResult.Disabled>(
                manager.check(manual = false, autoUpdateEnabled = false, lastCheckedEpochMs = 0L, skippedVersion = null) {},
            )
            assertEquals(0, fetchCount)

            var savedTs = 0L
            assertIs<UpdateCheckResult.UpdateAvailable>(
                manager.check(manual = false, autoUpdateEnabled = true, lastCheckedEpochMs = 0L, skippedVersion = null) {
                    savedTs = it
                },
            )
            assertEquals(1_000_000L, savedTs)
            assertEquals(1, fetchCount)

            nowMs += 60_000L
            assertIs<UpdateCheckResult.Throttled>(
                manager.check(manual = false, autoUpdateEnabled = true, lastCheckedEpochMs = savedTs, skippedVersion = null) {},
            )
            assertEquals(1, fetchCount)

            assertIs<UpdateCheckResult.UpdateAvailable>(
                manager.check(manual = true, autoUpdateEnabled = false, lastCheckedEpochMs = savedTs, skippedVersion = null) {},
            )
            assertEquals(2, fetchCount)

            nowMs += MelodiaUpdateManager.THROTTLE_24H_MS + 1L
            assertIs<UpdateCheckResult.Skipped>(
                manager.check(manual = false, autoUpdateEnabled = true, lastCheckedEpochMs = savedTs, skippedVersion = "v2.9.0") {},
            )
            assertEquals(3, fetchCount)

            val failingSource =
                object : UpdateSource {
                    override suspend fun fetchLatestRelease(): Result<MelodiaReleaseInfo?> = Result.failure(IllegalStateException("404"))
                }
            val failMgr = MelodiaUpdateManager(failingSource, currentVersionProvider = { "2.8.0" }, clockMillis = { nowMs })
            assertIs<UpdateCheckResult.UpToDate>(
                failMgr.check(manual = false, autoUpdateEnabled = true, lastCheckedEpochMs = 0L, skippedVersion = null) {},
            )
            assertIs<UpdateCheckResult.Error>(
                failMgr.check(manual = true, autoUpdateEnabled = true, lastCheckedEpochMs = 0L, skippedVersion = null) {},
            )
        }

    @Test
    fun centralLinksContainOnlyApprovedHosts() {
        val links =
            listOfNotNull(
                MelodiaLinks.sourceRepositoryUrl,
                MelodiaLinks.releasesPageUrl,
                MelodiaLinks.releasesApiUrl,
                MelodiaLinks.gplLicenseUrl,
                MelodiaLinks.issueTrackerUrl,
            )
        links.forEach { raw ->
            val parsed = Url(raw)
            assertEquals("https", parsed.protocol.name.lowercase())
            assertTrue(parsed.host.lowercase() in MelodiaLinks.ALLOWED_LINK_HOSTS, "Disallowed host in MelodiaLinks: ${parsed.host}")
        }
    }
}
