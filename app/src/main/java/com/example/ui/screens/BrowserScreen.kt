package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DarkInk
import com.example.ui.theme.ElectricRed
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SnapYellow
import com.example.ui.theme.SnapYellowMuted
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

private data class BrowserBookmark(
    val label: String,
    val url: String
)

private val quickBrowserBookmarks = listOf(
    BrowserBookmark("YouTube", "https://m.youtube.com"),
    BrowserBookmark("Vimeo", "https://vimeo.com/watch"),
    BrowserBookmark("SoundCloud", "https://soundcloud.com/discover"),
    BrowserBookmark("TikTok", "https://www.tiktok.com"),
    BrowserBookmark("Instagram", "https://www.instagram.com")
)

private fun isSupportedPageOrStream(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    return lower.contains("youtube.com/watch") ||
        lower.contains("youtu.be/") ||
        lower.contains("youtube.com/shorts/") ||
        lower.contains("vimeo.com/") ||
        lower.contains("tiktok.com/") ||
        lower.contains("soundcloud.com/") ||
        lower.contains("instagram.com/reel") ||
        lower.contains("instagram.com/p/") ||
        lower.contains("x.com/") ||
        lower.contains("twitter.com/") ||
        isDirectMediaStreamUrl(lower)
}

private fun isDirectMediaStreamUrl(lowerUrl: String): Boolean {
    return lowerUrl.contains(".mp4") ||
        lowerUrl.contains(".m3u8") ||
        lowerUrl.contains(".mpd") ||
        lowerUrl.contains(".webm") ||
        lowerUrl.contains(".mp3") ||
        lowerUrl.contains(".m4a")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    onExtractUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current

    var currentUrl by remember { mutableStateOf("https://m.youtube.com") }
    var addressInput by remember { mutableStateOf("https://m.youtube.com") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    val detectedStreams = remember { mutableStateListOf<String>() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    fun navigateTo(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        val resolved = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.google.com/search?q=${android.net.Uri.encode(trimmed)}"
        }
        addressInput = resolved
        currentUrl = resolved
        detectedStreams.clear()
        webViewRef?.loadUrl(resolved)
    }

    val isCurrentPageExtractable = isSupportedPageOrStream(currentUrl) || detectedStreams.isNotEmpty()
    val preferredDownloadUrl = if (isSupportedPageOrStream(currentUrl)) {
        currentUrl
    } else {
        detectedStreams.firstOrNull() ?: currentUrl
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .testTag("browser_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Browser Address & Controls Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalSurface)
                    .border(1.dp, SubtleBorder)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("browser_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = if (canGoBack) TextPrimary else TextSecondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    IconButton(
                        onClick = { webViewRef?.goForward() },
                        enabled = canGoForward,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("browser_forward_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Forward",
                            tint = if (canGoForward) TextPrimary else TextSecondary.copy(alpha = 0.4f),
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Surface(
                        color = ObsidianBackground,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .border(1.dp, SubtleBorder, RoundedCornerShape(20.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = "URL",
                                tint = SnapYellow,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            BasicTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                                cursorBrush = SolidColor(SnapYellow),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        focusManager.clearFocus()
                                        navigateTo(addressInput)
                                    }
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("browser_address_input")
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (isLoading) webViewRef?.stopLoading() else webViewRef?.reload()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("browser_reload_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reload page",
                            tint = TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickBrowserBookmarks.forEach { site ->
                        val active = currentUrl.contains(
                            site.url.removePrefix("https://").substringBefore("/"),
                            ignoreCase = true
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) SnapYellowMuted else ElevatedSurface)
                                .border(
                                    1.dp,
                                    if (active) SnapYellow.copy(alpha = 0.6f) else SubtleBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    focusManager.clearFocus()
                                    navigateTo(site.url)
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                                .testTag("browser_bookmark_${site.label.lowercase()}")
                        ) {
                            Text(
                                text = site.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) SnapYellow else TextPrimary,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = isLoading && loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    color = SnapYellow,
                    trackColor = CharcoalSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            }

            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                                isLoading = newProgress in 1..99
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressInput = url
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressInput = url
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                isLoading = false
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString()
                                if (!reqUrl.isNullOrBlank() && isDirectMediaStreamUrl(reqUrl.lowercase(Locale.US))) {
                                    view?.post {
                                        if (!detectedStreams.contains(reqUrl) && detectedStreams.size < 6) {
                                            detectedStreams.add(0, reqUrl)
                                        }
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }

                        loadUrl(currentUrl)
                        webViewRef = this
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        // Floating Electric Gold Download FAB when supported media page or stream is detected
        AnimatedVisibility(
            visible = isCurrentPageExtractable,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 18.dp)
        ) {
            ExtendedFloatingActionButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onExtractUrl(preferredDownloadUrl)
                },
                containerColor = SnapYellow,
                contentColor = DarkInk,
                shape = CircleShape,
                modifier = Modifier.testTag("browser_download_fab"),
                icon = {
                    BadgedBox(
                        badge = {
                            if (detectedStreams.isNotEmpty()) {
                                Badge(
                                    containerColor = ElectricRed,
                                    contentColor = TextPrimary
                                ) {
                                    Text(
                                        text = detectedStreams.size.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Download detected media"
                        )
                    }
                },
                text = {
                    Text(
                        text = if (detectedStreams.isNotEmpty()) {
                            "Download (${detectedStreams.size})"
                        } else {
                            "Download Media"
                        },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}
