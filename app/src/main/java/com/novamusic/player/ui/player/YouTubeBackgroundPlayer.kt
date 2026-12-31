package com.novamusic.player.ui.player

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.net.http.SslError
import android.os.Build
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
import androidx.annotation.Keep
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.novamusic.player.data.youtube.YouTubeUrlBuilder
import com.novamusic.player.ui.youtube.ALLOWED_WEBVIEW_HOSTS
import com.novamusic.player.ui.youtube.CLIENT_IDENTITY_BASE_URL
import com.novamusic.player.ui.youtube.CLIENT_IDENTITY_ORIGIN
import kotlinx.coroutines.delay

/**
 * Non-interactive, strictly muted full-screen YouTube IFrame Player API background surface
 * for Now Playing. Uses Crop / Cover scaling (16:9 aspect fill) with zero black letterbox bars,
 * stays behind all player controls, and never interrupts or replaces NOVA's audio playback.
 *
 * Strictly complies with YouTube terms: uses the official IFrame Player API inside WebView
 * with no video downloading and no direct stream extraction.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun YouTubeBackgroundPlayer(
    videoId: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onEmbedError: (videoId: String, errorCode: Int) -> Unit = { _, _ -> }
) {
    val safeVideoId = remember(videoId) { videoId.trim() }
    if (!YouTubeUrlBuilder.isValidVideoId(safeVideoId)) return

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentOnEmbedError by rememberUpdatedState(onEmbedError)

    var webViewRef by remember(safeVideoId) { mutableStateOf<WebView?>(null) }
    var playerReady by remember(safeVideoId) { mutableStateOf(false) }
    var isVideoActivelyPlaying by remember(safeVideoId) { mutableStateOf(false) }
    var hasFailed by remember(safeVideoId) { mutableStateOf(false) }
    var isForeground by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val currentIsForeground by rememberUpdatedState(isForeground)

    // Timeout guard: if the iframe never transitions to PLAYING (e.g. blocked or stalled),
    // stay on the album cover instead of keeping a hidden stuck WebView alive.
    LaunchedEffect(safeVideoId, isForeground) {
        if (!isForeground || hasFailed || isVideoActivelyPlaying) return@LaunchedEffect
        delay(BACKGROUND_INIT_TIMEOUT_MS)
        if (!isVideoActivelyPlaying && !hasFailed) {
            hasFailed = true
            currentOnEmbedError(safeVideoId, ERROR_INIT_TIMEOUT)
        }
    }

    // Sync play/pause state with NOVA's actual audio playback & app lifecycle.
    LaunchedEffect(playerReady, isPlaying, isForeground, hasFailed) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!playerReady || hasFailed) return@LaunchedEffect
        val shouldPlay = isPlaying && isForeground
        if (shouldPlay) {
            wv.evaluateJavascript(
                "if(window.novaBgSetPlaying){window.novaBgSetPlaying(true);}",
                null
            )
        } else {
            wv.evaluateJavascript(
                "if(window.novaBgSetPlaying){window.novaBgSetPlaying(false);}",
                null
            )
        }
    }

    DisposableEffect(lifecycleOwner, safeVideoId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isForeground = true
                    webViewRef?.onResume()
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    isForeground = false
                    webViewRef?.let { wv ->
                        wv.evaluateJavascript(
                            "if(window.novaBgSetPlaying){window.novaBgSetPlaying(false);}",
                            null
                        )
                        wv.onPause()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            webViewRef?.let { destroyBackgroundWebView(it) }
            webViewRef = null
        }
    }

    if (hasFailed) return

    // Fade in smoothly only after YouTube confirms playback started (state == PLAYING).
    val videoAlpha by animateFloatAsState(
        targetValue = if (isVideoActivelyPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "yt_bg_alpha"
    )

    val htmlPayload = remember(safeVideoId) {
        buildBackgroundIFrameHtml(
            videoId = safeVideoId,
            origin = CLIENT_IDENTITY_ORIGIN
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        val containerWidth = maxWidth
        val containerHeight = maxHeight
        val containerAspect = if (containerHeight.value > 0f) {
            containerWidth.value / containerHeight.value
        } else {
            VIDEO_ASPECT_RATIO
        }

        // Crop / Cover scaling: expand the 16:9 YouTube frame so it completely fills the container
        // in both portrait and landscape without black letterbox bars.
        val coverWidth = if (containerAspect < VIDEO_ASPECT_RATIO) {
            containerHeight * VIDEO_ASPECT_RATIO
        } else {
            containerWidth
        }
        val coverHeight = if (containerAspect < VIDEO_ASPECT_RATIO) {
            containerHeight
        } else {
            containerWidth / VIDEO_ASPECT_RATIO
        }

        Box(
            modifier = Modifier
                .requiredSize(width = coverWidth, height = coverHeight)
                .graphicsLayer { alpha = videoAlpha }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        isFocusable = false
                        isFocusableInTouchMode = false
                        isClickable = false
                        isLongClickable = false
                        isHorizontalScrollBarEnabled = false
                        isVerticalScrollBarEnabled = false
                        overScrollMode = WebView.OVER_SCROLL_NEVER
                        setOnTouchListener { _, _ -> true }

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            cacheMode = WebSettings.LOAD_DEFAULT
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            setSupportZoom(false)
                            builtInZoomControls = false
                            displayZoomControls = false
                            userAgentString = settings.userAgentString
                                .replace("; wv", "")
                                .trim()
                        }

                        runCatching {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }

                        val bridge = NovaBackgroundYouTubeBridge(
                            onPlayerReady = {
                                post {
                                    playerReady = true
                                    val shouldPlay = currentIsPlaying && currentIsForeground
                                    evaluateJavascript(
                                        "if(window.novaBgSetPlaying){window.novaBgSetPlaying($shouldPlay);}",
                                        null
                                    )
                                }
                            },
                            onPlayerStateChanged = { state ->
                                post {
                                    when (state) {
                                        YT_STATE_PLAYING -> {
                                            isVideoActivelyPlaying = true
                                        }
                                        YT_STATE_ENDED -> {
                                            if (currentIsPlaying && currentIsForeground) {
                                                evaluateJavascript(
                                                    "if(window.novaBgRestart){window.novaBgRestart();}",
                                                    null
                                                )
                                            }
                                        }
                                        YT_STATE_PAUSED -> {
                                            // Keep frame visible while user paused so resume is instant.
                                        }
                                    }
                                }
                            },
                            onPlayerError = { code ->
                                post {
                                    if (!hasFailed) {
                                        hasFailed = true
                                        isVideoActivelyPlaying = false
                                        currentOnEmbedError(safeVideoId, code)
                                    }
                                }
                            }
                        )
                        addJavascriptInterface(bridge, "NovaYouTubeBg")

                        webChromeClient = object : WebChromeClient() {}
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url ?: return true
                                val scheme = target.scheme?.lowercase().orEmpty()
                                val host = target.host?.lowercase().orEmpty()
                                // Block all external redirects/popups; background video is strictly non-interactive.
                                return !(scheme == "https" && host in ALLOWED_WEBVIEW_HOSTS)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    post {
                                        if (!hasFailed) {
                                            hasFailed = true
                                            isVideoActivelyPlaying = false
                                            currentOnEmbedError(safeVideoId, ERROR_NETWORK)
                                        }
                                    }
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                val status = errorResponse?.statusCode ?: return
                                if (request?.isForMainFrame == true && status >= 400) {
                                    post {
                                        if (!hasFailed) {
                                            hasFailed = true
                                            isVideoActivelyPlaying = false
                                            currentOnEmbedError(safeVideoId, status)
                                        }
                                    }
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                                post {
                                    if (!hasFailed) {
                                        hasFailed = true
                                        isVideoActivelyPlaying = false
                                        currentOnEmbedError(safeVideoId, ERROR_SSL)
                                    }
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                post {
                                    if (!hasFailed) {
                                        hasFailed = true
                                        isVideoActivelyPlaying = false
                                        currentOnEmbedError(safeVideoId, ERROR_RENDER_GONE)
                                    }
                                }
                                return true
                            }
                        }

                        loadDataWithBaseURL(
                            CLIENT_IDENTITY_BASE_URL,
                            htmlPayload,
                            "text/html",
                            "utf-8",
                            null
                        )
                        webViewRef = this
                    }
                },
                onRelease = { view ->
                    if (webViewRef === view) {
                        webViewRef = null
                    }
                    destroyBackgroundWebView(view)
                }
            )
        }
    }
}

private fun destroyBackgroundWebView(webView: WebView) {
    runCatching {
        webView.stopLoading()
        webView.removeJavascriptInterface("NovaYouTubeBg")
        webView.loadUrl("about:blank")
        webView.clearHistory()
        webView.removeAllViews()
        webView.destroy()
    }
}

@Keep
private class NovaBackgroundYouTubeBridge(
    private val onPlayerReady: () -> Unit,
    private val onPlayerStateChanged: (Int) -> Unit,
    private val onPlayerError: (Int) -> Unit
) {
    @JavascriptInterface
    fun onReady() {
        onPlayerReady()
    }

    @JavascriptInterface
    fun onStateChanged(state: Int) {
        onPlayerStateChanged(state)
    }

    @JavascriptInterface
    fun onError(code: Int) {
        onPlayerError(code)
    }
}

private fun buildBackgroundIFrameHtml(
    videoId: String,
    origin: String
): String {
    val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
    val encodedOrigin = Uri.encode(origin)
    val iframeSrc = buildString {
        append("https://www.youtube.com/embed/")
        append(safeId)
        append("?enablejsapi=1")
        append("&playsinline=1")
        append("&rel=0")
        append("&controls=0")
        append("&disablekb=1")
        append("&fs=0")
        append("&iv_load_policy=3")
        append("&modestbranding=1")
        append("&autoplay=1")
        append("&mute=1")
        append("&loop=1")
        append("&playlist=").append(safeId)
        append("&origin=").append(encodedOrigin)
        append("&widget_referrer=").append(encodedOrigin)
    }
    return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<meta name="referrer" content="strict-origin-when-cross-origin" />
<style>
  html, body {
    margin: 0;
    padding: 0;
    width: 100%;
    height: 100%;
    background: transparent;
    overflow: hidden;
    pointer-events: none;
  }
  #yt-bg-player {
    position: fixed;
    top: 0;
    left: 0;
    width: 100%;
    height: 100%;
    border: 0;
    pointer-events: none;
  }
</style>
</head>
<body>
<iframe
  id="yt-bg-player"
  src="$iframeSrc"
  referrerpolicy="strict-origin-when-cross-origin"
  allow="autoplay; encrypted-media; picture-in-picture"
  frameborder="0"
  tabindex="-1"
></iframe>
<script>
  var novaBgPlayer = null;
  var novaBgReady = false;
  var novaBgDesiredPlay = true;

  function ensureMuted(player) {
    try {
      if (player && typeof player.mute === 'function') player.mute();
      if (player && typeof player.setVolume === 'function') player.setVolume(0);
    } catch (e) {}
  }

  window.novaBgSetPlaying = function(shouldPlay) {
    novaBgDesiredPlay = !!shouldPlay;
    if (!novaBgReady || !novaBgPlayer) return;
    try {
      ensureMuted(novaBgPlayer);
      if (novaBgDesiredPlay) {
        if (typeof novaBgPlayer.playVideo === 'function') novaBgPlayer.playVideo();
      } else {
        if (typeof novaBgPlayer.pauseVideo === 'function') novaBgPlayer.pauseVideo();
      }
    } catch (e) {}
  };

  window.novaBgRestart = function() {
    if (!novaBgReady || !novaBgPlayer) return;
    try {
      ensureMuted(novaBgPlayer);
      if (typeof novaBgPlayer.seekTo === 'function') novaBgPlayer.seekTo(0, true);
      if (novaBgDesiredPlay && typeof novaBgPlayer.playVideo === 'function') {
        novaBgPlayer.playVideo();
      }
    } catch (e) {}
  };

  function onYouTubeIframeAPIReady() {
    try {
      novaBgPlayer = new YT.Player('yt-bg-player', {
        events: {
          onReady: function(event) {
            novaBgReady = true;
            ensureMuted(event.target);
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onReady();
            if (novaBgDesiredPlay) {
              try { event.target.playVideo(); } catch (e) {}
            } else {
              try { event.target.pauseVideo(); } catch (e) {}
            }
          },
          onStateChange: function(event) {
            ensureMuted(event.target);
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onStateChanged(event.data);
          },
          onError: function(event) {
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError(event.data || -1);
          }
        }
      });
    } catch (e) {
      if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError(-1);
    }
  }

  (function loadApi() {
    var tag = document.createElement('script');
    tag.src = 'https://www.youtube.com/iframe_api';
    tag.onerror = function() {
      if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError($ERROR_SCRIPT_LOAD);
    };
    var firstScriptTag = document.getElementsByTagName('script')[0];
    if (firstScriptTag && firstScriptTag.parentNode) {
      firstScriptTag.parentNode.insertBefore(tag, firstScriptTag);
    } else {
      document.head.appendChild(tag);
    }
  })();
</script>
</body>
</html>
""".trimIndent()
}

private const val VIDEO_ASPECT_RATIO = 16f / 9f
private const val BACKGROUND_INIT_TIMEOUT_MS = 12_000L
private const val YT_STATE_ENDED = 0
private const val YT_STATE_PLAYING = 1
private const val YT_STATE_PAUSED = 2
private const val ERROR_SCRIPT_LOAD = -1001
private const val ERROR_NETWORK = -1002
private const val ERROR_RENDER_GONE = -1003
private const val ERROR_SSL = -1004
private const val ERROR_INIT_TIMEOUT = -1005
