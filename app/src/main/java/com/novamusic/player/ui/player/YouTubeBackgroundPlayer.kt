package com.novamusic.player.ui.player

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.http.SslError
import android.view.View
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Non-interactive, strictly muted full-screen YouTube IFrame Player API background surface
 * for Now Playing. Uses Crop / Cover scaling (16:9 aspect fill) with zero black letterbox bars,
 * stays behind all player controls, disables subtitles/captions via both URL parameters and
 * runtime IFrame API calls, and never interrupts or replaces NOVA's audio playback.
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

    val disposedFlag = remember(safeVideoId) { AtomicBoolean(false) }
    val transparentPoster = remember { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }

    var webViewRef by remember(safeVideoId) { mutableStateOf<WebView?>(null) }
    var playerReady by remember(safeVideoId) { mutableStateOf(false) }
    var hasRenderedFrame by remember(safeVideoId) { mutableStateOf(false) }
    var hasFailed by remember(safeVideoId) { mutableStateOf(false) }
    var isForeground by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val currentIsForeground by rememberUpdatedState(isForeground)

    // Timeout guard: only time out while actively playing in the foreground without a confirmed
    // video frame (never time out while the user intentionally paused playback).
    LaunchedEffect(safeVideoId, isForeground, isPlaying, hasRenderedFrame, hasFailed) {
        if (!isForeground || !isPlaying || hasFailed || hasRenderedFrame) return@LaunchedEffect
        delay(BACKGROUND_INIT_TIMEOUT_MS)
        if (!disposedFlag.get() && !hasRenderedFrame && !hasFailed && currentIsPlaying && currentIsForeground) {
            hasFailed = true
            currentOnEmbedError(safeVideoId, ERROR_INIT_TIMEOUT)
        }
    }

    // Sync play/pause state with NOVA's actual audio playback & app lifecycle.
    LaunchedEffect(playerReady, isPlaying, isForeground, hasFailed) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (disposedFlag.get() || !playerReady || hasFailed) return@LaunchedEffect
        val shouldPlay = isPlaying && isForeground
        wv.evaluateJavascript(
            "if(window.novaBgSetPlaying){window.novaBgSetPlaying($shouldPlay);}",
            null
        )
    }

    DisposableEffect(lifecycleOwner, safeVideoId) {
        val observer = LifecycleEventObserver { _, event ->
            if (disposedFlag.get()) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isForeground = true
                    webViewRef?.let { wv ->
                        wv.onResume()
                        wv.invalidate()
                        if (playerReady && !hasFailed) {
                            val shouldPlay = currentIsPlaying
                            wv.evaluateJavascript(
                                "if(window.novaBgSetPlaying){window.novaBgSetPlaying($shouldPlay);}" +
                                    "if($shouldPlay && window.novaBgVerifyFrame){window.novaBgVerifyFrame();}",
                                null
                            )
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isForeground = false
                    webViewRef?.let { wv ->
                        wv.evaluateJavascript(
                            "if(window.novaBgSetPlaying){window.novaBgSetPlaying(false);}",
                            null
                        )
                        wv.onPause()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    isForeground = false
                    // Android may discard WebView GPU surfaces when fully stopped; fade back to
                    // album artwork until a fresh post-resume frame is confirmed.
                    hasRenderedFrame = false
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
            disposedFlag.set(true)
            lifecycleOwner.lifecycle.removeObserver(observer)
            val wv = webViewRef
            webViewRef = null
            if (wv != null) {
                destroyBackgroundWebViewOnce(wv)
            }
        }
    }

    if (hasFailed) return

    // Fade in smoothly only after YouTube confirms playback started and a frame has progressed.
    // While loading, keep a tiny non-zero alpha (visually invisible on 8-bit displays) so Chromium's
    // compositor does not cull or suspend frame decoding on the WebView surface.
    val videoAlpha by animateFloatAsState(
        targetValue = if (hasRenderedFrame) 1f else 0.001f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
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
                        // Use an opaque black background and default hardware-accelerated layer
                        // so Chromium avoids transparent-surface blending & partial/black frames.
                        setBackgroundColor(AndroidColor.BLACK)
                        setLayerType(View.LAYER_TYPE_NONE, null)
                        visibility = View.VISIBLE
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
                            // Exact 1:1 CSS viewport matching container dimensions prevents
                            // zoomed-out or clipped initial frames inside requiredSize().
                            loadWithOverviewMode = false
                            useWideViewPort = false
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

                        fun reportFailure(code: Int) {
                            if (disposedFlag.get() || hasFailed) return
                            hasFailed = true
                            hasRenderedFrame = false
                            currentOnEmbedError(safeVideoId, code)
                        }

                        val bridge = NovaBackgroundYouTubeBridge(
                            onPlayerReady = {
                                post {
                                    if (disposedFlag.get() || hasFailed) return@post
                                    playerReady = true
                                    val shouldPlay = currentIsPlaying && currentIsForeground
                                    evaluateJavascript(
                                        "if(window.novaBgSetPlaying){window.novaBgSetPlaying($shouldPlay);}" +
                                            "if(window.novaBgSuppressCaptions){window.novaBgSuppressCaptions();}",
                                        null
                                    )
                                }
                            },
                            onFirstFrameReady = {
                                post {
                                    if (disposedFlag.get() || hasFailed) return@post
                                    if (currentIsForeground) {
                                        hasRenderedFrame = true
                                    }
                                }
                            },
                            onPlayerStateChanged = { state ->
                                post {
                                    if (disposedFlag.get() || hasFailed) return@post
                                    when (state) {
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
                                post { reportFailure(code) }
                            }
                        )
                        addJavascriptInterface(bridge, "NovaYouTubeBg")

                        webChromeClient = object : WebChromeClient() {
                            override fun getDefaultVideoPoster(): Bitmap = transparentPoster
                        }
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
                                    post { reportFailure(ERROR_NETWORK) }
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                val status = errorResponse?.statusCode ?: return
                                if (request?.isForMainFrame == true && status >= 400) {
                                    post { reportFailure(status) }
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                                post { reportFailure(ERROR_SSL) }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                post { reportFailure(ERROR_RENDER_GONE) }
                                return true
                            }
                        }

                        loadDataWithBaseURL(
                            CLIENT_IDENTITY_BASE_URL,
                            htmlPayload,
                            "text/html",
                            "utf-8",
                            CLIENT_IDENTITY_BASE_URL
                        )
                        webViewRef = this
                    }
                },
                onRelease = { view ->
                    disposedFlag.set(true)
                    if (webViewRef === view) {
                        webViewRef = null
                    }
                    destroyBackgroundWebViewOnce(view)
                }
            )
        }
    }
}

private fun destroyBackgroundWebViewOnce(webView: WebView) {
    if (webView.tag == WEBVIEW_RELEASED_TAG) return
    webView.tag = WEBVIEW_RELEASED_TAG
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
    private val onFirstFrameReady: () -> Unit,
    private val onPlayerStateChanged: (Int) -> Unit,
    private val onPlayerError: (Int) -> Unit
) {
    @JavascriptInterface
    fun onReady() {
        onPlayerReady()
    }

    @JavascriptInterface
    fun onFirstFrame() {
        onFirstFrameReady()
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

internal fun buildBackgroundYouTubeEmbedUrl(
    videoId: String,
    origin: String
): String {
    val safeId = videoId.trim().takeIf { YouTubeUrlBuilder.isValidVideoId(it) }.orEmpty()
    if (safeId.isEmpty()) return ""
    val encodedOrigin = YouTubeUrlBuilder.encodeParam(origin)
    return buildString {
        append("https://www.youtube.com/embed/")
        append(safeId)
        append("?enablejsapi=1")
        append("&playsinline=1")
        append("&rel=0")
        append("&controls=0")
        append("&disablekb=1")
        append("&fs=0")
        append("&cc_load_policy=0")
        append("&iv_load_policy=3")
        append("&modestbranding=1")
        append("&autoplay=1")
        append("&mute=1")
        append("&loop=1")
        append("&playlist=").append(safeId)
        append("&origin=").append(encodedOrigin)
        append("&widget_referrer=").append(encodedOrigin)
    }
}

internal fun buildBackgroundIFrameHtml(
    videoId: String,
    origin: String
): String {
    val embedUrl = buildBackgroundYouTubeEmbedUrl(videoId = videoId, origin = origin)
    if (embedUrl.isEmpty()) return ""
    val iframeSrcAttr = embedUrl.replace("&", "&amp;")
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
    background: #000;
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
    background: #000;
    pointer-events: none;
  }
</style>
</head>
<body>
<iframe
  id="yt-bg-player"
  src="$iframeSrcAttr"
  referrerpolicy="strict-origin-when-cross-origin"
  allow="autoplay; encrypted-media; picture-in-picture"
  frameborder="0"
  tabindex="-1"
></iframe>
<script>
  var novaBgPlayer = null;
  var novaBgReady = false;
  var novaBgDesiredPlay = true;
  var novaBgFrameConfirmed = false;
  var novaBgFrameTimer = null;
  var novaBgApiTimer = null;
  var novaBgCaptionTimer = null;

  function ensureMuted(player) {
    try {
      if (player && typeof player.mute === 'function') player.mute();
      if (player && typeof player.setVolume === 'function') player.setVolume(0);
    } catch (e) {}
  }

  function disableCaptions(player) {
    if (!player) return;
    try {
      if (typeof player.unloadModule === 'function') {
        try { player.unloadModule('captions'); } catch (e) {}
        try { player.unloadModule('cc'); } catch (e) {}
      }
      if (typeof player.setOption === 'function') {
        try { player.setOption('captions', 'track', {}); } catch (e) {}
        try { player.setOption('captions', 'reload', false); } catch (e) {}
        try { player.setOption('cc', 'track', {}); } catch (e) {}
      }
    } catch (e) {}
  }

  function scheduleCaptionSweep(player) {
    disableCaptions(player);
    if (novaBgCaptionTimer) clearTimeout(novaBgCaptionTimer);
    novaBgCaptionTimer = setTimeout(function() {
      disableCaptions(novaBgPlayer);
    }, 650);
  }

  function stopFrameWatcher() {
    if (novaBgFrameTimer) {
      clearInterval(novaBgFrameTimer);
      novaBgFrameTimer = null;
    }
  }

  function notifyFirstFrameAfterPaint() {
    if (!novaBgFrameConfirmed || !window.NovaYouTubeBg) return;
    if (typeof window.requestAnimationFrame === 'function') {
      window.requestAnimationFrame(function() {
        window.requestAnimationFrame(function() {
          if (novaBgFrameConfirmed && window.NovaYouTubeBg) {
            window.NovaYouTubeBg.onFirstFrame();
          }
        });
      });
    } else {
      window.NovaYouTubeBg.onFirstFrame();
    }
  }

  function startFrameWatcher() {
    if (novaBgFrameConfirmed || !novaBgDesiredPlay) return;
    stopFrameWatcher();
    var attempts = 0;
    novaBgFrameTimer = setInterval(function() {
      attempts++;
      if (!novaBgReady || !novaBgPlayer || !novaBgDesiredPlay || novaBgFrameConfirmed) {
        stopFrameWatcher();
        return;
      }
      try {
        var state = (typeof novaBgPlayer.getPlayerState === 'function') ? novaBgPlayer.getPlayerState() : -1;
        var currentTime = (typeof novaBgPlayer.getCurrentTime === 'function') ? novaBgPlayer.getCurrentTime() : 0;
        if (state === 1 && currentTime > 0.05) {
          novaBgFrameConfirmed = true;
          stopFrameWatcher();
          ensureMuted(novaBgPlayer);
          disableCaptions(novaBgPlayer);
          notifyFirstFrameAfterPaint();
        } else if (attempts >= 90) {
          stopFrameWatcher();
        }
      } catch (e) {
        stopFrameWatcher();
      }
    }, 120);
  }

  window.novaBgSuppressCaptions = function() {
    scheduleCaptionSweep(novaBgPlayer);
  };

  window.novaBgVerifyFrame = function() {
    if (!novaBgReady || !novaBgPlayer) return;
    ensureMuted(novaBgPlayer);
    scheduleCaptionSweep(novaBgPlayer);
    if (!novaBgDesiredPlay) return;
    try {
      var state = (typeof novaBgPlayer.getPlayerState === 'function') ? novaBgPlayer.getPlayerState() : -1;
      if (state !== 1 && typeof novaBgPlayer.playVideo === 'function') {
        novaBgPlayer.playVideo();
      }
      novaBgFrameConfirmed = false;
      startFrameWatcher();
    } catch (e) {}
  };

  window.novaBgSetPlaying = function(shouldPlay) {
    novaBgDesiredPlay = !!shouldPlay;
    if (!novaBgReady || !novaBgPlayer) return;
    try {
      ensureMuted(novaBgPlayer);
      disableCaptions(novaBgPlayer);
      if (novaBgDesiredPlay) {
        if (typeof novaBgPlayer.playVideo === 'function') novaBgPlayer.playVideo();
        if (!novaBgFrameConfirmed) startFrameWatcher();
      } else {
        stopFrameWatcher();
        if (typeof novaBgPlayer.pauseVideo === 'function') novaBgPlayer.pauseVideo();
      }
    } catch (e) {}
  };

  window.novaBgRestart = function() {
    if (!novaBgReady || !novaBgPlayer) return;
    try {
      ensureMuted(novaBgPlayer);
      scheduleCaptionSweep(novaBgPlayer);
      if (typeof novaBgPlayer.seekTo === 'function') novaBgPlayer.seekTo(0, true);
      if (novaBgDesiredPlay && typeof novaBgPlayer.playVideo === 'function') {
        novaBgPlayer.playVideo();
      }
    } catch (e) {}
  };

  function onYouTubeIframeAPIReady() {
    if (novaBgApiTimer) {
      clearTimeout(novaBgApiTimer);
      novaBgApiTimer = null;
    }
    try {
      novaBgPlayer = new YT.Player('yt-bg-player', {
        events: {
          onReady: function(event) {
            novaBgReady = true;
            ensureMuted(event.target);
            scheduleCaptionSweep(event.target);
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onReady();
            if (novaBgDesiredPlay) {
              try { event.target.playVideo(); } catch (e) {}
              startFrameWatcher();
            } else {
              try { event.target.pauseVideo(); } catch (e) {}
            }
          },
          onApiChange: function(event) {
            ensureMuted(event.target);
            disableCaptions(event.target);
          },
          onStateChange: function(event) {
            ensureMuted(event.target);
            disableCaptions(event.target);
            if (event.data === 1) {
              scheduleCaptionSweep(event.target);
              if (!novaBgFrameConfirmed) startFrameWatcher();
            } else if (event.data === 3 || event.data === 5) {
              disableCaptions(event.target);
            }
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onStateChanged(event.data);
          },
          onAutoplayBlocked: function() {
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError($ERROR_AUTOPLAY_BLOCKED);
          },
          onError: function(event) {
            stopFrameWatcher();
            var code = Number(event && event.data);
            if (!isFinite(code)) code = -1;
            if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError(code);
          }
        }
      });
    } catch (e) {
      if (window.NovaYouTubeBg) window.NovaYouTubeBg.onError(-1);
    }
  }

  novaBgApiTimer = setTimeout(function() {
    if (!novaBgReady && window.NovaYouTubeBg) {
      window.NovaYouTubeBg.onError($ERROR_SCRIPT_LOAD);
    }
  }, 10000);

  (function loadApi() {
    var tag = document.createElement('script');
    tag.src = 'https://www.youtube.com/iframe_api';
    tag.onerror = function() {
      if (novaBgApiTimer) {
        clearTimeout(novaBgApiTimer);
        novaBgApiTimer = null;
      }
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
private const val BACKGROUND_INIT_TIMEOUT_MS = 14_000L
private const val WEBVIEW_RELEASED_TAG = "nova_yt_bg_released"
private const val YT_STATE_ENDED = 0
private const val YT_STATE_PAUSED = 2
private const val ERROR_SCRIPT_LOAD = -1001
private const val ERROR_NETWORK = -1002
private const val ERROR_RENDER_GONE = -1003
private const val ERROR_SSL = -1004
private const val ERROR_INIT_TIMEOUT = -1005
private const val ERROR_AUTOPLAY_BLOCKED = -1006
