package com.example.services

import com.example.BuildConfig
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class GitHubReleaseResponse(
    @Json(name = "tag_name") val tagName: String,
    @Json(name = "name") val releaseName: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "html_url") val htmlUrl: String? = null,
    @Json(name = "published_at") val publishedAt: String? = null
)

interface GitHubReleasesApi {
    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun getLatestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): GitHubReleaseResponse
}

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    fun formatted(): String = "v$major.$minor.$patch"

    companion object {
        fun normalizeTag(rawTag: String): String {
            return rawTag.trim().removePrefix("v").removePrefix("V")
        }

        fun parse(rawVersion: String): SemanticVersion {
            val cleaned = normalizeTag(rawVersion)
                .substringBefore("-")
                .substringBefore("+")
            val parts = cleaned.split(".")
            val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return SemanticVersion(major, minor, patch)
        }
    }
}

data class AppReleaseInfo(
    val currentVersionTag: String,
    val latestVersionTag: String,
    val releaseTitle: String,
    val releaseNotes: List<String>,
    val downloadUrl: String,
    val isSimulatedPreview: Boolean = false
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersionTag: String, val note: String) : UpdateCheckResult
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class Error(val currentVersionTag: String, val message: String) : UpdateCheckResult
}

class UpdateService {

    companion object {
        /**
         * Configure your GitHub repository owner & name to check GitHub Releases automatically.
         * Leave GITHUB_OWNER blank ("") for safe offline/local mode until your repository is published.
         */
        const val GITHUB_OWNER: String = "sonjinwoo10s-hash"
        const val GITHUB_REPO: String = "zeus"

        fun currentVersionName(): String = SemanticVersion.normalizeTag(BuildConfig.VERSION_NAME)
        fun currentVersionTag(): String = "v${currentVersionName()}"
        fun currentVersionCode(): Int = BuildConfig.VERSION_CODE
    }

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val gitHubApi: GitHubReleasesApi by lazy {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        Retrofit.Builder()
            .baseUrl("https://api.github.com/")
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(GitHubReleasesApi::class.java)
    }

    suspend fun checkForUpdates(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentTag = currentVersionTag()
        val currentSemVer = SemanticVersion.parse(BuildConfig.VERSION_NAME)

        if (GITHUB_OWNER.isBlank() || GITHUB_REPO.isBlank()) {
            return@withContext UpdateCheckResult.UpToDate(
                currentVersionTag = currentTag,
                note = "Running latest local build ($currentTag)"
            )
        }

        return@withContext runCatching {
            val remote = gitHubApi.getLatestRelease(GITHUB_OWNER, GITHUB_REPO)
            val remoteSemVer = SemanticVersion.parse(remote.tagName)
            val normalizedRemoteTag = "v${SemanticVersion.normalizeTag(remote.tagName)}"

            if (remoteSemVer > currentSemVer) {
                val parsedNotes = remote.body
                    .orEmpty()
                    .lines()
                    .map { it.trim().removePrefix("-").removePrefix("*").trim() }
                    .filter { it.isNotBlank() }
                    .take(5)
                    .ifEmpty {
                        listOf(
                            "Performance improvements and faster link analysis",
                            "Updated HD MP4 & MP3 extraction reliability",
                            "Signed with locked ZEUS release certificate"
                        )
                    }

                UpdateCheckResult.UpdateAvailable(
                    AppReleaseInfo(
                        currentVersionTag = currentTag,
                        latestVersionTag = normalizedRemoteTag,
                        releaseTitle = remote.releaseName?.takeIf { it.isNotBlank() }
                            ?: "ZEUS $normalizedRemoteTag",
                        releaseNotes = parsedNotes,
                        downloadUrl = remote.htmlUrl
                            ?: "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest",
                        isSimulatedPreview = false
                    )
                )
            } else {
                UpdateCheckResult.UpToDate(
                    currentVersionTag = currentTag,
                    note = "ZEUS $currentTag is up to date"
                )
            }
        }.getOrElse { error ->
            UpdateCheckResult.Error(
                currentVersionTag = currentTag,
                message = error.localizedMessage ?: "Unable to reach update server"
            )
        }
    }

    fun createPreviewUpdate(): AppReleaseInfo {
        val current = SemanticVersion.parse(BuildConfig.VERSION_NAME)
        val next = SemanticVersion(current.major, current.minor, current.patch + 1)
        val repoUrl = if (GITHUB_OWNER.isNotBlank()) {
            "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        } else {
            "https://github.com/releases"
        }
        return AppReleaseInfo(
            currentVersionTag = currentVersionTag(),
            latestVersionTag = next.formatted(),
            releaseTitle = "ZEUS ${next.formatted()} — Turbo Engine",
            releaseNotes = listOf(
                "Faster 1080p Full HD MP4 & MP3 320K stream parsing",
                "Improved background queue recovery & speed stabilization",
                "Signed with locked ZEUS release key for seamless in-place update"
            ),
            downloadUrl = repoUrl,
            isSimulatedPreview = true
        )
    }
}
