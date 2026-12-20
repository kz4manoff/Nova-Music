package com.novamusic.player.ui.youtube

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.annotation.Keep
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.novamusic.player.data.youtube.YouTubePlaybackRequest
import com.novamusic.player.data.youtube.YouTubeUrlBuilder
import com.novamusic.player.data.youtube.YouTubeVideoItem
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.discover.DiscoverArtwork
import com.novamusic.player.ui.theme.LocalNovaColors

private val ALLOWED_WEBVIEW_HOSTS = setOf(
    "www.youtube.com",
    "youtube.com",
    "m.youtube.com",
    "www.youtube-nocookie.com",
    "youtube-nocookie.com",
    "s.ytimg.com",
    "i.ytimg.com"
)

@Keep
private class NovaYouTubeBridge(
    private val onPlayerReady: () -> Unit,
    private val onVideoEnded: () -> Unit,
    private val onPlayerError: (Int) -> Unit
) {
    @JavascriptInterface
    fun onReady() {
        onPlayerReady()
    }

    @JavascriptInterface
    fun onStateChanged(state: Int) {
        if (state == 0) { // YT.PlayerState.ENDED
            onVideoEnded()
        }
    }

    @JavascriptInterface
    fun onError(code: Int) {
        onPlayerError(code)
    }
}

/**
 * Policy-compliant YouTube playback overlay hosted with the official YouTube IFrame Player API.
 * Never extracts audio streams, bypasses ads/restrictions, or feeds YouTube URLs to Media3 ExoPlayer.
 */
@Composable
fun YouTubeIFramePlayerSheet(
    request: YouTubePlaybackRequest,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onAddToPlaylist: (YouTubeVideoItem) -> Unit,
    onDismiss: () -> Unit
) {
    val current = request.currentItem ?: return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary

    var isLoading by remember(current.videoId, request.startedAtMs) { mutableStateOf(true) }
    var playerErrorCode by remember(current.videoId, request.startedAtMs) { mutableIntStateOf(0) }
    var webViewFailed by remember(current.videoId, request.startedAtMs) { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler(onBack = onDismiss)

    DisposableEffect(lifecycleOwner, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    webViewRef?.evaluateJavascript("try{if(player&&player.pauseVideo)player.pauseVideo();}catch(e){}", null)
                    webViewRef?.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    webViewRef?.onResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (novaColors.isLight) Color(0xFFF6F6F9).copy(alpha = 0.98f)
                else Color(0xFF07070A).copy(alpha = 0.98f)
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Close YouTube player",
                    size = 40.dp,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        YouTubeSourceBadge()
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Official YouTube Player",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = current.channelTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                LiquidGlassIconButton(
                    icon = Icons.Rounded.OpenInNew,
                    contentDescription = "Open in YouTube app",
                    size = 40.dp,
                    onClick = { openYouTubeExternally(context, current.videoId) }
                )
            }

            // Embedded YouTube IFrame Player Container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black)
                    .border(0.75.dp, novaColors.glassBorderTop, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (playerErrorCode != 0 || webViewFailed || !YouTubeUrlBuilder.isValidVideoId(current.videoId)) {
                    YouTubeEmbedErrorCard(
                        errorCode = playerErrorCode,
                        onOpenExternal = { openYouTubeExternally(context, current.videoId) },
                        onRetry = {
                            playerErrorCode = 0
                            webViewFailed = false
                            isLoading = true
                            webViewRef?.loadDataWithBaseURL(
                                "https://www.youtube.com",
                                buildYouTubeIFrameHtml(current.videoId),
                                "text/html",
                                "utf-8",
                                null
                            )
                        }
                    )
                } else {
                    YouTubeWebViewPlayer(
                        videoId = current.videoId,
                        onWebViewCreated = { webViewRef = it },
                        onReady = { isLoading = false },
                        onEnded = {
                            if (request.items.size > 1) {
                                onNext()
                            }
                        },
                        onError = { code ->
                            isLoading = false
                            if (code == -1) {
                                webViewFailed = true
                            } else {
                                playerErrorCode = code
                            }
                        }
                    )
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = accent,
                            modifier = Modifier.size(30.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Track Metadata + Actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Text(
                    text = current.title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(
                        current.channelTitle.takeIf { it.isNotBlank() },
                        current.durationFormatted.takeIf { it.isNotBlank() },
                        current.viewCountLabel.takeIf { it.isNotBlank() },
                        current.publishedDateLabel.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous YouTube video",
                        size = 42.dp,
                        onClick = onPrevious
                    )
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = "Next YouTube video",
                        size = 42.dp,
                        onClick = onNext
                    )
                    LiquidGlassButton(
                        onClick = { onAddToPlaylist(current) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlaylistAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Save to Playlist",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    LiquidGlassButton(
                        onClick = { openYouTubeExternally(context, current.videoId) },
                        highlighted = true,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "YouTube",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Up Next / In-Memory YouTube Queue
            Text(
                text = "YouTube Queue (${request.items.size})",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = request.items,
                    key = { idx, item -> "ytq_${idx}_${item.videoId}" }
                ) { idx, item ->
                    val isActive = idx == request.currentIndex
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(10.dp),
                        onClick = { onSelectQueueIndex(idx) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DiscoverArtwork(
                                url = item.thumbnailUrl,
                                contentDescription = item.title,
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(44.dp),
                                shape = RoundedCornerShape(10.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (isActive) accent else MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = listOfNotNull(
                                        item.channelTitle.takeIf { it.isNotBlank() },
                                        item.durationFormatted.takeIf { it.isNotBlank() }
                                    ).joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Now playing",
                                    tint = accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Playback uses the official YouTube IFrame Player API. Closing stops playback.",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeWebViewPlayer(
    videoId: String,
    onWebViewCreated: (WebView) -> Unit,
    onReady: () -> Unit,
    onEnded: () -> Unit,
    onError: (Int) -> Unit
) {
    val context = LocalContext.current
    val html = remember(videoId) { buildYouTubeIFrameHtml(videoId) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.BLACK)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    loadWithOverviewMode = true
                    useWideViewPort = true
                }
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return true
                        val scheme = uri.scheme?.lowercase().orEmpty()
                        val host = uri.host?.lowercase().orEmpty()
                        if (scheme == "https" && host in ALLOWED_WEBVIEW_HOSTS) {
                            return false
                        }
                        if (scheme == "https") {
                            openHttpsUrlExternally(context, uri.toString())
                        }
                        return true
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            onError(-1)
                        }
                    }
                }
                addJavascriptInterface(
                    NovaYouTubeBridge(
                        onPlayerReady = { post(onReady) },
                        onVideoEnded = { post(onEnded) },
                        onPlayerError = { code -> post { onError(code) } }
                    ),
                    "NovaYTBridge"
                )
                tag = videoId
                loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
                onWebViewCreated(this)
            }
        },
        update = { wv ->
            if (wv.tag != videoId) {
                wv.tag = videoId
                wv.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
            }
            onWebViewCreated(wv)
        },
        onRelease = { wv ->
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.removeJavascriptInterface("NovaYTBridge")
                wv.destroy()
            }
        }
    )
}

@Composable
private fun YouTubeEmbedErrorCard(
    errorCode: Int,
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit
) {
    val message = when (errorCode) {
        101, 150 -> "The video owner disabled embedded playback. Watch it directly on YouTube."
        100 -> "This video is unavailable or private on YouTube."
        else -> "Couldn't load the embedded YouTube player."
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (errorCode != 101 && errorCode != 150 && errorCode != 100) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFF0033))
                    .clickable(onClick = onOpenExternal)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Open in YouTube",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
            }
        }
    }
}

private fun buildYouTubeIFrameHtml(rawVideoId: String): String {
    val safeId = if (YouTubeUrlBuilder.isValidVideoId(rawVideoId)) rawVideoId.trim() else ""
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
          <style>
            html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
            #player { width: 100%; height: 100%; }
          </style>
        </head>
        <body>
          <div id="player"></div>
          <script src="https://www.youtube.com/iframe_api"></script>
          <script>
            var player;
            function onYouTubeIframeAPIReady() {
              player = new YT.Player('player', {
                videoId: '$safeId',
                playerVars: {
                  autoplay: 1,
                  playsinline: 1,
                  rel: 0,
                  modestbranding: 1,
                  origin: 'https://www.youtube.com'
                },
                events: {
                  onReady: function(event) {
                    if (window.NovaYTBridge) window.NovaYTBridge.onReady();
                    try { event.target.playVideo(); } catch(e) {}
                  },
                  onStateChange: function(event) {
                    if (window.NovaYTBridge) window.NovaYTBridge.onStateChanged(event.data);
                  },
                  onError: function(event) {
                    if (window.NovaYTBridge) window.NovaYTBridge.onError(event.data);
                  }
                }
              });
            }
          </script>
        </body>
        </html>
    """.trimIndent()
}

fun openYouTubeExternally(context: Context, videoId: String) {
    val url = YouTubeUrlBuilder.watchUrl(videoId)
    openHttpsUrlExternally(context, url)
}

private fun openHttpsUrlExternally(context: Context, url: String) {
    if (!url.startsWith("https://", ignoreCase = true)) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
