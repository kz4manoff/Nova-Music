package com.novamusic.player.ui.youtube

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.novamusic.player.BuildConfig
import com.novamusic.player.data.youtube.YouTubePlaybackRequest
import com.novamusic.player.data.youtube.YouTubeUrlBuilder
import com.novamusic.player.data.youtube.YouTubeVideoItem
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.discover.DiscoverArtwork
import com.novamusic.player.ui.theme.LocalNovaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "NovaYouTubeDiag"
internal const val CLIENT_IDENTITY_HOST = "com.novamusic.player"
internal const val CLIENT_IDENTITY_BASE_URL = "https://com.novamusic.player/"
internal const val CLIENT_IDENTITY_ORIGIN = "https://com.novamusic.player"
private const val MAX_DIAG_EVENTS = 80

private const val DIAG_ERROR_SCRIPT_LOAD = -1001
private const val DIAG_ERROR_RENDER_GONE = -1003

internal val ALLOWED_WEBVIEW_HOSTS = setOf(
    CLIENT_IDENTITY_HOST,
    "www.youtube.com",
    "youtube.com",
    "m.youtube.com",
    "www.youtube-nocookie.com",
    "youtube-nocookie.com",
    "s.ytimg.com",
    "i.ytimg.com"
)

private data class YouTubeDiagState(
    val videoId: String = "",
    val isValidVideoId: Boolean = false,
    val baseUrl: String = CLIENT_IDENTITY_BASE_URL,
    val origin: String = CLIENT_IDENTITY_ORIGIN,
    val lastUrl: String = "(none)",
    val initState: String = "INIT",
    val iframeErrorCode: Int? = null,
    val lastWebViewError: String? = null,
    val lastHttpError: String? = null,
    val lastSslError: String? = null,
    val lastConsoleError: String? = null,
    val lastPlayerState: String? = null
)

private fun describeIFrameErrorCode(code: Int): String = when (code) {
    2 -> "Invalid parameter / video ID (code 2)"
    5 -> "HTML5 player error (code 5)"
    100 -> "Video not found, removed, or private (code 100)"
    101 -> "Owner disallowed embedded playback (code 101)"
    150 -> "Owner disallowed embedded playback (code 150)"
    152 -> "Embedding/playback restricted (code 152)"
    153 -> "Video player configuration / missing client identity or Referer error (code 153)"
    DIAG_ERROR_SCRIPT_LOAD -> "Failed to load https://www.youtube.com/iframe_api ($code)"
    DIAG_ERROR_RENDER_GONE -> "WebView renderer process terminated ($code)"
    else -> if (code < 0) "WebView error code $code" else "YouTube IFrame error code $code"
}

private fun describePlayerState(state: Int): String = when (state) {
    -1 -> "UNSTARTED (-1)"
    0 -> "ENDED (0)"
    1 -> "PLAYING (1)"
    2 -> "PAUSED (2)"
    3 -> "BUFFERING (3)"
    5 -> "CUED (5)"
    else -> "UNKNOWN ($state)"
}

private fun diagTimestamp(): String =
    SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

@Keep
private class NovaYouTubeBridge(
    private val onPlayerReady: () -> Unit,
    private val onVideoEnded: () -> Unit,
    private val onPlayerStateChanged: (Int) -> Unit,
    private val onPlayerError: (Int) -> Unit,
    private val onInitState: (String) -> Unit,
    private val onDiagLog: (String, String) -> Unit
) {
    @JavascriptInterface
    fun onReady() {
        onPlayerReady()
    }

    @JavascriptInterface
    fun onStateChanged(state: Int) {
        onPlayerStateChanged(state)
        if (state == 0) { // YT.PlayerState.ENDED
            onVideoEnded()
        }
    }

    @JavascriptInterface
    fun onError(code: Int) {
        onPlayerError(code)
    }

    @JavascriptInterface
    fun onInitState(state: String) {
        onInitState(state)
    }

    @JavascriptInterface
    fun onLog(level: String, message: String) {
        onDiagLog(level, message)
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

    val validVideoId = YouTubeUrlBuilder.isValidVideoId(current.videoId)
    var isLoading by remember(current.videoId, request.startedAtMs) { mutableStateOf(true) }
    var playerErrorCode by remember(current.videoId, request.startedAtMs) { mutableIntStateOf(0) }
    var webViewFailed by remember(current.videoId, request.startedAtMs) { mutableStateOf(false) }
    var showDiagnostics by remember(current.videoId, request.startedAtMs) { mutableStateOf(false) }
    var reportCopied by remember { mutableStateOf(false) }
    var retryAttempt by remember(current.videoId, request.startedAtMs) { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    var diagState by remember(current.videoId, request.startedAtMs) {
        mutableStateOf(
            YouTubeDiagState(
                videoId = current.videoId,
                isValidVideoId = validVideoId,
                baseUrl = CLIENT_IDENTITY_BASE_URL,
                origin = CLIENT_IDENTITY_ORIGIN,
                initState = if (validVideoId) "INIT" else "INVALID_VIDEO_ID"
            )
        )
    }
    val diagEvents = remember(current.videoId, request.startedAtMs) { mutableStateListOf<String>() }

    fun recordEvent(tag: String, message: String, isError: Boolean = false) {
        val line = "${diagTimestamp()} [$tag] $message"
        if (isError) Log.e(TAG, line) else Log.d(TAG, line)
        diagEvents.add(line)
        if (diagEvents.size > MAX_DIAG_EVENTS) {
            diagEvents.removeAt(0)
        }
    }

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
                    icon = Icons.Rounded.BugReport,
                    contentDescription = "Toggle YouTube diagnostics",
                    size = 40.dp,
                    onClick = { showDiagnostics = !showDiagnostics }
                )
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
                if (playerErrorCode != 0 || webViewFailed || !validVideoId) {
                    YouTubeEmbedErrorCard(
                        errorCode = playerErrorCode,
                        diagState = diagState,
                        onOpenExternal = { openYouTubeExternally(context, current.videoId) },
                        onShowDiagnostics = { showDiagnostics = true },
                        onRetry = {
                            val nextAttempt = retryAttempt + 1
                            recordEvent("RETRY", "Recreating WebView (attempt=$nextAttempt)")
                            playerErrorCode = 0
                            webViewFailed = false
                            isLoading = true
                            diagState = diagState.copy(
                                initState = "RETRY_LOAD($nextAttempt)",
                                iframeErrorCode = null,
                                lastWebViewError = null,
                                lastHttpError = null,
                                lastSslError = null
                            )
                            retryAttempt = nextAttempt
                        }
                    )
                } else {
                    key(current.videoId, request.startedAtMs, retryAttempt) {
                        YouTubeWebViewPlayer(
                            videoId = current.videoId,
                            onWebViewCreated = { webViewRef = it },
                            onWebViewReleased = { released ->
                                if (webViewRef === released) webViewRef = null
                            },
                        onReady = {
                            isLoading = false
                            diagState = diagState.copy(initState = "PLAYER_READY")
                            recordEvent("PLAYER", "onReady fired for videoId=${current.videoId}")
                        },
                        onPlayerStateChanged = { state ->
                            val label = describePlayerState(state)
                            diagState = diagState.copy(lastPlayerState = label)
                            recordEvent("STATE", "onStateChange=$label")
                        },
                        onInitState = { state ->
                            diagState = diagState.copy(initState = state)
                            recordEvent("INIT", state)
                        },
                        onPageUrl = { event, url ->
                            diagState = diagState.copy(lastUrl = url)
                            recordEvent(event, url)
                        },
                        onConsoleLog = { level, detail, isErr ->
                            if (isErr) {
                                diagState = diagState.copy(lastConsoleError = detail)
                            }
                            recordEvent("CONSOLE:$level", detail, isError = isErr)
                        },
                        onHttpError = { detail, isMainFrame ->
                            diagState = diagState.copy(lastHttpError = detail)
                            recordEvent(if (isMainFrame) "HTTP_MAIN" else "HTTP_SUB", detail, isError = true)
                        },
                        onNetworkError = { detail, isMainFrame ->
                            diagState = diagState.copy(lastWebViewError = detail)
                            recordEvent(if (isMainFrame) "NET_MAIN" else "NET_SUB", detail, isError = true)
                        },
                        onSslError = { detail ->
                            diagState = diagState.copy(lastSslError = detail)
                            recordEvent("SSL", detail, isError = true)
                        },
                        onNavEvent = { decision, detail ->
                            recordEvent("NAV:$decision", detail, isError = decision == "BLOCKED")
                        },
                        onDiagLog = { level, message ->
                            val isErr = level.contains("ERR", ignoreCase = true) || level.contains("REJECT", ignoreCase = true)
                            if (isErr) {
                                diagState = diagState.copy(lastConsoleError = message)
                            }
                            recordEvent("JS:$level", message, isError = isErr)
                        },
                        onEnded = {
                            if (request.items.size > 1) {
                                onNext()
                            }
                        },
                        onError = { code ->
                            isLoading = false
                            val label = describeIFrameErrorCode(code)
                            recordEvent("ERROR", label, isError = true)
                            if (code < 0) {
                                diagState = diagState.copy(
                                    initState = "ERROR($code)",
                                    iframeErrorCode = code
                                )
                                webViewFailed = true
                            } else {
                                diagState = diagState.copy(
                                    initState = "IFRAME_ERROR($code)",
                                    iframeErrorCode = code
                                )
                                playerErrorCode = code
                            }
                        }
                    )
                    }
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = accent,
                            modifier = Modifier.size(30.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                }
            }

            if (showDiagnostics) {
                Spacer(modifier = Modifier.height(10.dp))
                YouTubeDiagnosticsPanel(
                    diagState = diagState,
                    events = diagEvents,
                    copied = reportCopied,
                    onCopyReport = {
                        val report = buildYouTubeDiagnosticReport(context, diagState, diagEvents)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("NOVA YouTube Diagnostics", report))
                        Log.i(TAG, "Copied YouTube diagnostic report (${diagEvents.size} events)")
                        reportCopied = true
                    },
                    onClose = { showDiagnostics = false }
                )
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
    onWebViewReleased: (WebView) -> Unit,
    onReady: () -> Unit,
    onPlayerStateChanged: (Int) -> Unit,
    onInitState: (String) -> Unit,
    onPageUrl: (String, String) -> Unit,
    onConsoleLog: (String, String, Boolean) -> Unit,
    onHttpError: (String, Boolean) -> Unit,
    onNetworkError: (String, Boolean) -> Unit,
    onSslError: (String) -> Unit,
    onNavEvent: (String, String) -> Unit,
    onDiagLog: (String, String) -> Unit,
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
                runCatching {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                        val msg = consoleMessage ?: return false
                        val level = msg.messageLevel()?.name ?: "LOG"
                        val isErr = msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR ||
                            msg.messageLevel() == ConsoleMessage.MessageLevel.WARNING
                        val detail = "${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})"
                        onConsoleLog(level, detail, isErr)
                        return super.onConsoleMessage(consoleMessage)
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        onPageUrl("PAGE_START", url.orEmpty())
                        onInitState("PAGE_STARTED")
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        onPageUrl("PAGE_FINISH", url.orEmpty())
                        onInitState("PAGE_FINISHED")
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return true
                        val scheme = uri.scheme?.lowercase().orEmpty()
                        val host = uri.host?.lowercase().orEmpty()
                        val isMain = request.isForMainFrame
                        val urlStr = uri.toString()
                        if (!isMain) {
                            if (scheme == "https") {
                                onNavEvent("ALLOW_SUB", urlStr)
                                return false
                            }
                            onNavEvent("BLOCKED_SUB", "scheme=$scheme $urlStr")
                            return true
                        }
                        if (scheme == "https" && host in ALLOWED_WEBVIEW_HOSTS) {
                            onNavEvent("ALLOW_MAIN", urlStr)
                            return false
                        }
                        if (scheme == "https") {
                            onNavEvent("EXTERNAL", urlStr)
                            openHttpsUrlExternally(context, urlStr)
                        } else {
                            onNavEvent("BLOCKED", "scheme=$scheme $urlStr")
                        }
                        return true
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        val isMain = request?.isForMainFrame == true
                        val code = error?.errorCode ?: -1
                        val desc = error?.description?.toString().orEmpty()
                        val url = request?.url?.toString().orEmpty()
                        onNetworkError("code=$code desc=\"$desc\" url=$url", isMain)
                        if (isMain) {
                            onError(code)
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        val isMain = request?.isForMainFrame == true
                        val status = errorResponse?.statusCode ?: -1
                        val reason = errorResponse?.reasonPhrase.orEmpty()
                        val url = request?.url?.toString().orEmpty()
                        onHttpError("status=$status reason=\"$reason\" url=$url", isMain)
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?
                    ) {
                        val primary = error?.primaryError ?: -1
                        val url = error?.url.orEmpty()
                        onSslError("primaryError=$primary url=$url")
                        handler?.cancel()
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        val didCrash = detail?.didCrash() ?: false
                        onNetworkError("renderProcessGone didCrash=$didCrash", true)
                        onError(DIAG_ERROR_RENDER_GONE)
                        return true
                    }
                }
                addJavascriptInterface(
                    NovaYouTubeBridge(
                        onPlayerReady = { post(onReady) },
                        onVideoEnded = { post(onEnded) },
                        onPlayerStateChanged = { state -> post { onPlayerStateChanged(state) } },
                        onPlayerError = { code -> post { onError(code) } },
                        onInitState = { state -> post { onInitState(state) } },
                        onDiagLog = { level, message -> post { onDiagLog(level, message) } }
                    ),
                    "NovaYTBridge"
                )
                tag = videoId
                onPageUrl("LOAD_DATA", "baseUrl=$CLIENT_IDENTITY_BASE_URL videoId=$videoId")
                loadDataWithBaseURL(
                    CLIENT_IDENTITY_BASE_URL,
                    html,
                    "text/html",
                    "utf-8",
                    CLIENT_IDENTITY_BASE_URL
                )
                onWebViewCreated(this)
            }
        },
        update = { wv ->
            if (wv.tag != videoId) {
                wv.tag = videoId
                onPageUrl("LOAD_DATA_UPDATE", "baseUrl=$CLIENT_IDENTITY_BASE_URL videoId=$videoId")
                wv.loadDataWithBaseURL(
                    CLIENT_IDENTITY_BASE_URL,
                    html,
                    "text/html",
                    "utf-8",
                    CLIENT_IDENTITY_BASE_URL
                )
            }
            onWebViewCreated(wv)
        },
        onRelease = { wv ->
            Log.d(TAG, "${diagTimestamp()} [LIFECYCLE] WebView released")
            onWebViewReleased(wv)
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
    diagState: YouTubeDiagState,
    onOpenExternal: () -> Unit,
    onShowDiagnostics: () -> Unit,
    onRetry: () -> Unit
) {
    val message = when {
        !diagState.isValidVideoId -> "Invalid YouTube video ID: '${diagState.videoId}'."
        errorCode == 101 || errorCode == 150 -> "The video owner disabled embedded playback (code $errorCode). Watch it directly on YouTube."
        errorCode == 100 -> "This video is unavailable or private on YouTube (code 100)."
        errorCode != 0 -> "Couldn't load the embedded YouTube player.\n${describeIFrameErrorCode(errorCode)}"
        else -> "Couldn't load the embedded YouTube player."
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        val extraDetail = diagState.lastWebViewError
            ?: diagState.lastHttpError
            ?: diagState.lastSslError
            ?: diagState.lastConsoleError
        if (!extraDetail.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = extraDetail,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                ),
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (errorCode != 101 && errorCode != 150 && errorCode != 100) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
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
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(onClick = onShowDiagnostics)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Diagnostics",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFF0033))
                    .clickable(onClick = onOpenExternal)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "YouTube",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun YouTubeDiagnosticsPanel(
    diagState: YouTubeDiagState,
    events: List<String>,
    copied: Boolean,
    onCopyReport: () -> Unit,
    onClose: () -> Unit
) {
    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(210.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.BugReport,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "YouTube Player Diagnostics",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .clickable(onClick = onCopyReport)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copy diagnostic report",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (copied) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close diagnostics",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onClose)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DiagLine("videoId", "${diagState.videoId} (valid=${diagState.isValidVideoId})")
                DiagLine("initState", diagState.initState)
                DiagLine("iFrameError", diagState.iframeErrorCode?.let { "$it — ${describeIFrameErrorCode(it)}" } ?: "none")
                DiagLine("playerState", diagState.lastPlayerState ?: "none")
                DiagLine("baseUrl", diagState.baseUrl)
                DiagLine("origin", diagState.origin)
                DiagLine("lastUrl", diagState.lastUrl)
                diagState.lastWebViewError?.let { DiagLine("networkErr", it) }
                diagState.lastHttpError?.let { DiagLine("httpErr", it) }
                diagState.lastSslError?.let { DiagLine("sslErr", it) }
                diagState.lastConsoleError?.let { DiagLine("consoleErr", it) }
                if (events.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "--- Events (${events.size}) ---",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    events.asReversed().forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 13.sp
                            ),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = 13.sp
        ),
        color = MaterialTheme.colorScheme.onBackground
    )
}

private fun buildYouTubeDiagnosticReport(
    context: Context,
    diagState: YouTubeDiagState,
    events: List<String>
): String = buildString {
    val webViewPkg = runCatching {
        WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" }
    }.getOrNull() ?: "unknown"
    appendLine("NOVA MUSIC YouTube Player Diagnostic Report")
    appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) [${BuildConfig.BUILD_TYPE}]")
    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    appendLine("WebView: $webViewPkg")
    appendLine("PackageName: ${context.packageName}")
    appendLine("VideoId: ${diagState.videoId} (valid=${diagState.isValidVideoId})")
    appendLine("BaseUrl: ${diagState.baseUrl}")
    appendLine("Origin: ${diagState.origin}")
    appendLine("InitState: ${diagState.initState}")
    appendLine("IFrameErrorCode: ${diagState.iframeErrorCode?.let { "$it (${describeIFrameErrorCode(it)})" } ?: "none"}")
    appendLine("LastPlayerState: ${diagState.lastPlayerState ?: "none"}")
    appendLine("LastUrl: ${diagState.lastUrl}")
    appendLine("LastWebViewError: ${diagState.lastWebViewError ?: "none"}")
    appendLine("LastHttpError: ${diagState.lastHttpError ?: "none"}")
    appendLine("LastSslError: ${diagState.lastSslError ?: "none"}")
    appendLine("LastConsoleError: ${diagState.lastConsoleError ?: "none"}")
    appendLine("Events (${events.size}):")
    events.forEach { appendLine("  $it") }
}

private fun buildYouTubeIFrameHtml(rawVideoId: String): String {
    val safeId = if (YouTubeUrlBuilder.isValidVideoId(rawVideoId)) rawVideoId.trim() else ""
    val encodedOrigin = YouTubeUrlBuilder.encodeParam(CLIENT_IDENTITY_ORIGIN)
    val iframeSrc = "https://www.youtube.com/embed/$safeId" +
        "?enablejsapi=1&amp;playsinline=1&amp;rel=0&amp;autoplay=1" +
        "&amp;origin=$encodedOrigin&amp;widget_referrer=$encodedOrigin"
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
          <meta name="referrer" content="strict-origin-when-cross-origin">
          <style>
            html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000; overflow: hidden; }
            #player { position: absolute; top: 0; left: 0; width: 100%; height: 100%; border: 0; }
          </style>
        </head>
        <body>
          <iframe
            id="player"
            width="100%"
            height="100%"
            src="$iframeSrc"
            title="YouTube video player"
            frameborder="0"
            referrerpolicy="strict-origin-when-cross-origin"
            allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share; fullscreen"
            allowfullscreen>
          </iframe>
          <script>
            window.onerror = function(msg, src, line, col) {
              if (window.NovaYTBridge) {
                window.NovaYTBridge.onLog('JS_ERROR', msg + ' @ ' + src + ':' + line + ':' + col);
              }
            };
            window.addEventListener('unhandledrejection', function(e) {
              if (window.NovaYTBridge) {
                window.NovaYTBridge.onLog('JS_REJECT', String(e.reason || e));
              }
            });
            var initResolved = false;
            var initWatchdog = setTimeout(function() {
              if (!initResolved && window.NovaYTBridge) {
                window.NovaYTBridge.onInitState('INIT_TIMEOUT_15S');
                window.NovaYTBridge.onLog('TIMEOUT', 'onReady/onError not fired within 15s; YT=' + (typeof YT) + ', origin=' + location.origin);
              }
            }, 15000);
          </script>
          <script src="https://www.youtube.com/iframe_api"
                  onload="if(window.NovaYTBridge){window.NovaYTBridge.onInitState('API_SCRIPT_LOADED');window.NovaYTBridge.onLog('SCRIPT','iframe_api loaded origin='+location.origin);}"
                  onerror="initResolved=true;clearTimeout(initWatchdog);if(window.NovaYTBridge){window.NovaYTBridge.onInitState('API_SCRIPT_ERROR');window.NovaYTBridge.onError($DIAG_ERROR_SCRIPT_LOAD);}"></script>
          <script>
            var player;
            function onYouTubeIframeAPIReady() {
              if (window.NovaYTBridge) window.NovaYTBridge.onInitState('API_READY');
              try {
                player = new YT.Player('player', {
                  events: {
                    onReady: function(event) {
                      initResolved = true;
                      clearTimeout(initWatchdog);
                      if (window.NovaYTBridge) window.NovaYTBridge.onReady();
                      try { event.target.playVideo(); } catch(e) {
                        if (window.NovaYTBridge) window.NovaYTBridge.onLog('JS_ERROR', 'playVideo failed: ' + e);
                      }
                    },
                    onStateChange: function(event) {
                      if (window.NovaYTBridge) window.NovaYTBridge.onStateChanged(event.data);
                    },
                    onError: function(event) {
                      initResolved = true;
                      clearTimeout(initWatchdog);
                      if (window.NovaYTBridge) window.NovaYTBridge.onError(event.data);
                    },
                    onAutoplayBlocked: function() {
                      if (window.NovaYTBridge) window.NovaYTBridge.onLog('WARN', 'onAutoplayBlocked fired');
                    }
                  }
                });
                if (window.NovaYTBridge) window.NovaYTBridge.onInitState('PLAYER_CREATED');
              } catch (e) {
                initResolved = true;
                clearTimeout(initWatchdog);
                if (window.NovaYTBridge) {
                  window.NovaYTBridge.onInitState('PLAYER_CREATE_ERROR');
                  window.NovaYTBridge.onLog('JS_ERROR', 'YT.Player threw: ' + e);
                }
              }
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
