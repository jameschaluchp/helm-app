package com.helm.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.webrtc.*
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class CameraReceiver(
    private val context: Context,
    sharedContext: EglBase.Context? = null,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val egl = EglBase.create(sharedContext)
    private val factory: PeerConnectionFactory
    private val generation = AtomicInteger()
    private val closed = AtomicBoolean(false)
    var track by mutableStateOf<VideoTrack?>(null)
        private set
    val eglContext: EglBase.Context get() = egl.eglBaseContext

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(helmDecoderFactory(eglContext))
            .createPeerConnectionFactory()
    }

    suspend fun receive(address: String, token: String, onStatus: (FeedStatus) -> Unit) {
        if (address.isBlank() || EndpointValidator.validateHttps(address) != null) {
            onStatus(FeedStatus("Invalid camera URL"))
            return
        }
        while (currentCoroutineContext().isActive) {
            val attempt = generation.incrementAndGet()
            var resource: String? = null
            var pc: PeerConnection? = null
            val video = AtomicReference<VideoTrack?>()
            val reconnect = AtomicBoolean(false)
            val frames = AtomicInteger()
            val lastFrame = AtomicLong()
            val width = AtomicInteger()
            val height = AtomicInteger()
            val observerSink = VideoSink { frame ->
                frames.incrementAndGet()
                lastFrame.set(SystemClock.elapsedRealtime())
                width.set(frame.rotatedWidth)
                height.set(frame.rotatedHeight)
            }
            try {
                onStatus(FeedStatus("Connecting"))
                val iceServers = fetchIceServers(address, token)
                val cfg = PeerConnection.RTCConfiguration(iceServers).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                }
                pc = factory.createPeerConnection(cfg, object : PeerConnection.Observer {
                    override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
                    override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                        if (s == PeerConnection.IceConnectionState.FAILED) reconnect.set(true)
                    }
                    override fun onIceConnectionReceivingChange(r: Boolean) {}
                    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
                    override fun onIceCandidate(c: IceCandidate?) {}
                    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
                    override fun onAddStream(s: MediaStream?) {}
                    override fun onRemoveStream(s: MediaStream?) {}
                    override fun onDataChannel(d: DataChannel?) { d?.close() }
                    override fun onRenegotiationNeeded() {}
                    override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                        (receiver?.track() as? VideoTrack)?.let { received ->
                            if (generation.get() == attempt && !closed.get()) {
                                video.set(received)
                                received.addSink(observerSink)
                                Handler(context.mainLooper).post {
                                    if (generation.get() == attempt && !closed.get()) track = received
                                }
                            }
                        }
                    }
                }) ?: error("PeerConnection failed")

                pc.addTransceiver(
                    MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                    RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
                )
                val offer = createOffer(pc)
                setDescription(pc, offer, local = true)
                withTimeout(8000) {
                    while (pc.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE) delay(50)
                }

                val (code, answerSdp, locHeader) = postSdp(address, token, pc.localDescription.description)
                if (code in listOf(401, 403)) {
                    onStatus(FeedStatus("Access denied"))
                    return
                }
                check(code == 201)
                resource = locHeader?.let { URI(address).resolve(it).toString() }
                setDescription(pc, SessionDescription(SessionDescription.Type.ANSWER, answerSdp), local = false)

                val started = SystemClock.elapsedRealtime()
                var prevBytes = 0L
                var prevReport = started
                while (currentCoroutineContext().isActive) {
                    delay(1000)
                    val now = SystemClock.elapsedRealtime()
                    val period = (now - prevReport).coerceAtLeast(1)
                    prevReport = now
                    val last = lastFrame.get()
                    val age = if (last == 0L) Long.MAX_VALUE else now - last
                    if (reconnect.get() || (age > 6000 && now - started > 10000)) error("Retry feed")
                    val fps = (frames.getAndSet(0) * 1000 / period).toInt()
                    val phase = when {
                        age < 1500 -> "Live"
                        last == 0L -> "Waiting for video"
                        else -> "Video stale"
                    }
                    pc.getStats { report ->
                        val inbound = report.statsMap.values.firstOrNull {
                            it.type == "inbound-rtp" && (it.members["kind"] == "video" || it.members["mediaType"] == "video")
                        }
                        val bytes = (inbound?.members?.get("bytesReceived") as? Number)?.toLong() ?: 0L
                        val kbps = if (prevBytes > 0) ((bytes - prevBytes).coerceAtLeast(0) * 8 / period).toInt() else 0
                        prevBytes = bytes
                        if (generation.get() == attempt && !closed.get()) {
                            onStatus(
                                FeedStatus(
                                    phase = phase,
                                    fps = fps,
                                    width = width.get(),
                                    height = height.get(),
                                    kbps = kbps,
                                    decoder = inbound?.members?.get("decoderImplementation")?.toString() ?: "Unverified",
                                )
                            )
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                onStatus(FeedStatus("Retrying"))
            } finally {
                withContext(NonCancellable) {
                    generation.incrementAndGet()
                    withContext(Dispatchers.Main.immediate) { track = null }
                    video.get()?.removeSink(observerSink)
                    pc?.close()
                    pc?.dispose()
                    resource?.let { loc -> runCatching { deleteResource(loc, token) } }
                }
            }
            delay(2000)
        }
    }

    private suspend fun fetchIceServers(url: String, token: String): List<PeerConnection.IceServer> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).method("OPTIONS", null).apply {
            if (token.isNotBlank()) header("Authorization", Credentials.basic("viewer", token))
        }.build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                resp.headers("Link").flatMap { link ->
                    link.split(',').mapNotNull { part ->
                        val iceUrl = Regex("<([^>]+)>").find(part)?.groupValues?.get(1) ?: return@mapNotNull null
                        if (!part.contains("ice-server")) return@mapNotNull null
                        fun attr(k: String) = Regex("$k=\"([^\"]*)\"").find(part)?.groupValues?.get(1) ?: ""
                        PeerConnection.IceServer.builder(iceUrl)
                            .setUsername(attr("username"))
                            .setPassword(attr("credential"))
                            .createIceServer()
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun postSdp(url: String, token: String, sdp: String): Triple<Int, String, String?> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .post(sdp.toRequestBody("application/sdp".toMediaType()))
            .header("Accept", "application/sdp")
            .apply { if (token.isNotBlank()) header("Authorization", Credentials.basic("viewer", token)) }
            .build()
        http.newCall(req).execute().use { resp ->
            Triple(resp.code, resp.body?.string().orEmpty(), resp.header("Location"))
        }
    }

    private suspend fun deleteResource(url: String, token: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).delete().apply {
            if (token.isNotBlank()) header("Authorization", Credentials.basic("viewer", token))
        }.build()
        http.newCall(req).execute().close()
    }

    fun dispose() {
        if (closed.compareAndSet(false, true)) {
            generation.incrementAndGet()
            track = null
            factory.dispose()
            egl.release()
        }
    }
}

private fun helmDecoderFactory(egl: EglBase.Context): VideoDecoderFactory {
    val defaultFactory = DefaultVideoDecoderFactory(egl)
    if (Build.HARDWARE != "ranchu" && Build.HARDWARE != "goldfish") return defaultFactory
    val swFactory = PlatformSoftwareVideoDecoderFactory(egl)
    return object : VideoDecoderFactory {
        override fun getSupportedCodecs() = defaultFactory.supportedCodecs
        override fun createDecoder(codec: VideoCodecInfo): VideoDecoder? =
            if (codec.name.equals("H264", true)) swFactory.createDecoder(codec) ?: defaultFactory.createDecoder(codec)
            else defaultFactory.createDecoder(codec)
    }
}

private suspend fun createOffer(pc: PeerConnection): SessionDescription = suspendCancellableCoroutine { cont ->
    pc.createOffer(object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) { if (cont.isActive) cont.resume(requireNotNull(sdp)) }
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException(err)) }
        override fun onSetFailure(err: String?) {}
    }, MediaConstraints())
}

private suspend fun setDescription(pc: PeerConnection, sdp: SessionDescription, local: Boolean) = suspendCancellableCoroutine<Unit> { cont ->
    val obs = object : SdpObserver {
        override fun onCreateSuccess(s: SessionDescription?) {}
        override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
        override fun onCreateFailure(err: String?) {}
        override fun onSetFailure(err: String?) { if (cont.isActive) cont.resumeWithException(IllegalStateException(err)) }
    }
    if (local) pc.setLocalDescription(obs, sdp) else pc.setRemoteDescription(obs, sdp)
}

internal data class CameraPair(val front: CameraReceiver?, val rear: CameraReceiver?)
internal val LocalCameras = staticCompositionLocalOf { CameraPair(null, null) }

@Composable
internal fun VideoSourceHost(state: HelmState, viewModel: HelmViewModel, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val hasStreams = state.config.frontWhepUrl.isNotBlank() || state.config.rearWhepUrl.isNotBlank()
    if (hasStreams && state.foreground) {
        val sharedEgl = remember(state.config) { EglBase.create() }
        val front = remember(sharedEgl) { CameraReceiver(context, sharedEgl.eglBaseContext) }
        val rear = remember(sharedEgl) { CameraReceiver(context, sharedEgl.eglBaseContext) }
        LaunchedEffect(front, rear, state.config) {
            try {
                coroutineScope {
                    launch { front.receive(state.config.frontWhepUrl, viewModel.bearerToken) { viewModel.onFeedStatus(false, it) } }
                    launch { rear.receive(state.config.rearWhepUrl, viewModel.bearerToken) { viewModel.onFeedStatus(true, it) } }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    front.dispose()
                    rear.dispose()
                    sharedEgl.release()
                }
            }
        }
        CompositionLocalProvider(LocalCameras provides CameraPair(front, rear)) { content() }
    } else {
        content()
    }
}

// TextureView-backed WebRTC sink so rounded corners and Compose modal z-order clip cleanly.
private class TextureVideoRenderer(context: Context) : TextureView(context), TextureView.SurfaceTextureListener, VideoSink {
    private val eglRenderer = EglRenderer("HelmInsetVideo")
    private val mainHandler = Handler(Looper.getMainLooper())
    private var fitImage = false
    private var frameAspect = 0f

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun init(sharedContext: EglBase.Context) {
        eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        if (isAvailable && surfaceTexture != null) {
            eglRenderer.createEglSurface(surfaceTexture)
            applyLayout()
        }
    }

    fun setFitImage(fit: Boolean) {
        if (fitImage == fit) return
        fitImage = fit
        applyLayout()
    }

    fun setCornerRadiusPx(radiusPx: Float) {
        if (radiusPx > 0f) {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
                }
            }
            clipToOutline = true
        } else {
            clipToOutline = false
        }
    }

    override fun onFrame(frame: VideoFrame) {
        val aspect = if (frame.rotatedHeight > 0) frame.rotatedWidth.toFloat() / frame.rotatedHeight else 0f
        if (aspect > 0f && kotlin.math.abs(aspect - frameAspect) > 0.01f) {
            frameAspect = aspect
            mainHandler.post { applyLayout() }
        }
        eglRenderer.onFrame(frame)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        eglRenderer.createEglSurface(surface)
        applyLayout()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        applyLayout()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val latch = CountDownLatch(1)
        eglRenderer.releaseEglSurface { latch.countDown() }
        latch.await(500, TimeUnit.MILLISECONDS)
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun applyLayout() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val viewAspect = w.toFloat() / h.toFloat()
        if (!fitImage || frameAspect <= 0f) {
            eglRenderer.setLayoutAspectRatio(viewAspect)
            setTransform(Matrix())
        } else {
            eglRenderer.setLayoutAspectRatio(frameAspect)
            val sx = if (frameAspect > viewAspect) 1f else frameAspect / viewAspect
            val sy = if (frameAspect > viewAspect) viewAspect / frameAspect else 1f
            setTransform(Matrix().apply { setScale(sx, sy, w / 2f, h / 2f) })
        }
    }

    fun release() {
        surfaceTextureListener = null
        eglRenderer.release()
    }
}

@Composable
internal fun RemoteVideoSurface(
    receiver: CameraReceiver?,
    inset: Boolean,
    fitImage: Boolean = false,
    cornerRadiusDp: Float = 0f,
    modifier: Modifier = Modifier,
) {
    if (receiver == null) return
    val context = LocalContext.current
    val radiusPx = with(LocalDensity.current) { cornerRadiusDp.dp.toPx() }
    val track = receiver.track

    if (inset || cornerRadiusDp > 0f) {
        val renderer = remember(receiver.eglContext) {
            TextureVideoRenderer(context).apply { init(receiver.eglContext) }
        }
        DisposableEffect(track, renderer) {
            track?.addSink(renderer)
            onDispose { track?.removeSink(renderer) }
        }
        DisposableEffect(renderer) { onDispose { renderer.release() } }
        Box(modifier) {
            AndroidView(
                factory = { renderer },
                modifier = Modifier.matchParentSize(),
                update = { view ->
                    view.setFitImage(fitImage)
                    view.setCornerRadiusPx(radiusPx)
                },
            )
        }
    } else {
        val renderer = remember(receiver.eglContext) {
            SurfaceViewRenderer(context).apply {
                init(receiver.eglContext, null)
                setZOrderMediaOverlay(false)
            }
        }
        DisposableEffect(track, renderer) {
            track?.addSink(renderer)
            onDispose { track?.removeSink(renderer) }
        }
        DisposableEffect(renderer) { onDispose { renderer.release() } }
        Box(modifier) {
            AndroidView(
                factory = { renderer },
                modifier = Modifier.matchParentSize(),
                update = { view ->
                    view.setScalingType(
                        if (fitImage) RendererCommon.ScalingType.SCALE_ASPECT_FIT
                        else RendererCommon.ScalingType.SCALE_ASPECT_FILL
                    )
                },
            )
        }
    }
}
