package com.theprobyte.browser

import android.app.Activity
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.util.Locale

/**
 * Filming with the phone itself, for Blockout studio: where the phone is in the room and how it's turned, so crouching,
 * leaning and stepping move the page's camera. Android's WebView has none of this for pages (Chrome has), so Kite asks
 * Google's ARCore and passes the place on. The page hears six numbers and a turn, never the camera's picture.
 *
 * Only [PAGE] can ask. It's given one end of a private line as it finishes loading ([offer], which Android delivers to
 * that site's own page and no frame inside it), and the pill asks for the camera first, as for any page. It ends when
 * the page says so, leaves, or is no longer on screen.
 */
object Room {
    private const val SITE = "https://theprobyte.github.io"
    private const val PAGE = "/world-builder/"
    /** What the page listens for. */
    private const val HELLO = "kite-room"
    private const val ON = "{\"k\":\"on\"}"

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var run: Run? = null

    /** Whether [url] is the page this is for. */
    fun meant(url: String): Boolean = url == SITE + PAGE || url.startsWith("$SITE$PAGE?") || url.startsWith("$SITE$PAGE#") ||
        url == "$SITE${PAGE}index.html"

    /** The page has loaded: if it's the one, it gets its line to Kite. */
    fun offer(w: KiteWeb, t: Tab, host: WebHost, url: String) {
        if (!meant(url)) return
        stop(w)
        w.room?.let { try { it.close() } catch (e: Exception) { } }
        val (ours, theirs) = w.createWebMessageChannel()
        w.room = ours
        ours.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage?) {
                when (message?.data) {
                    "start" -> start(w, t, host, port)
                    "stop" -> stop(w)
                }
            }
        }, main)
        w.postWebMessage(WebMessage(HELLO, arrayOf(theirs)), Uri.parse(SITE))
    }

    private fun start(w: KiteWeb, t: Tab, host: WebHost, port: WebMessagePort) {
        val a = w.context as? Activity
        if (a == null || !w.isAttachedToWindow || !meant(w.url ?: "")) { say(port, no("Kite isn't showing this page")); return }
        if (run?.web === w) { say(port, ON); return }
        host.asks(t, "your camera", {
            // The page may have gone while the pill waited.
            if (w.isAttachedToWindow && w.room === port && meant(w.url ?: "")) begin(a, w, port)
        }, { say(port, no("the camera wasn't allowed")) })
    }

    private fun begin(a: Activity, w: KiteWeb, port: WebMessagePort) {
        stopAll()
        try {
            // Google Play Services for AR does the work. Missing or old, Android offers it, and the page can ask again.
            if (ArCoreApk.getInstance().requestInstall(a, true) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                say(port, no("Google Play Services for AR is needed first. Install it, then tap Film again")); return
            }
        } catch (e: com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException) {
            say(port, no("Google Play Services for AR is needed, and it wasn't installed")); return
        } catch (e: Exception) { say(port, no("this phone can't follow its place in a room")); return }
        w.keepScreenOn = true
        run = Run(a, w, port).also { it.start() }
    }

    /** Ends it if [w] is the page using it. */
    fun stop(w: KiteWeb) { if (run?.web === w) stopAll() }

    fun stopAll() {
        val r = run ?: return
        run = null
        r.web.keepScreenOn = false
        r.quit()
        say(r.port, "{\"k\":\"end\"}")
    }

    /** It couldn't go on: the page hears [why]. */
    private fun failed(r: Run, why: String) {
        if (run !== r) return
        run = null
        r.web.keepScreenOn = false
        r.quit()
        say(r.port, no(why))
    }

    private fun no(why: String) = org.json.JSONObject().put("k", "no").put("why", why).toString()
    private fun say(p: WebMessagePort, s: String) { try { p.postMessage(WebMessage(s)) } catch (e: Exception) { } }

    /** A place and a turn as the page reads it. Always written with points, whatever the phone's language. */
    fun line(p: FloatArray, q: FloatArray, ok: Boolean): String = String.format(Locale.ROOT,
        "{\"k\":\"p\",\"ok\":%b,\"p\":[%.4f,%.4f,%.4f],\"q\":[%.5f,%.5f,%.5f,%.5f]}", ok, p[0], p[1], p[2], q[0], q[1], q[2], q[3])

    /** ARCore on its own thread, with a graphics surface nobody sees (it hands the camera to one, shown or not). */
    private class Run(private val a: Activity, val web: KiteWeb, val port: WebMessagePort) {
        private val thread = HandlerThread("room")
        private lateinit var hands: Handler
        @Volatile private var going = true
        private var session: Session? = null
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var turned = -1
        private var last: String? = null
        private val send = Runnable { if (run === this) last?.let { say(port, it) } }

        fun start() {
            thread.start()
            hands = Handler(thread.looper)
            hands.post {
                try { open() } catch (e: Throwable) {
                    val why = when (e) {
                        is com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException -> "this phone can't follow its place in a room"
                        is com.google.ar.core.exceptions.CameraNotAvailableException -> "another app is using the camera"
                        else -> "the room tracking didn't start"
                    }
                    main.post { failed(this, why) }
                    return@post
                }
                main.post { if (run === this) say(port, ON) }
                hands.post(step)
            }
        }

        fun quit() {
            going = false
            hands.post { close() }
            thread.quitSafely()
        }

        private fun open() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1))
            val got = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE), 0, got, 0, 1, n, 0) && n[0] > 0)
            context = EGL14.eglCreateContext(display, got[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreatePbufferSurface(display, got[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
            val s = Session(a)
            session = s
            s.configure(Config(s).apply {
                // Only the place matters: nothing about the room's surfaces or its light is worked out.
                updateMode = Config.UpdateMode.BLOCKING
                planeFindingMode = Config.PlaneFindingMode.DISABLED
                lightEstimationMode = Config.LightEstimationMode.DISABLED
                focusMode = Config.FocusMode.AUTO
            })
            s.setCameraTextureName(tex[0])
            facing(s)
            s.resume()
        }

        /** Which way up the phone's screen is, so level is level however it's held. */
        private fun facing(s: Session) {
            val r = a.display?.rotation ?: 0
            if (r == turned) return
            turned = r
            val b = a.windowManager.currentWindowMetrics.bounds
            s.setDisplayGeometry(r, b.width().coerceAtLeast(1), b.height().coerceAtLeast(1))
        }

        private val step: Runnable = object : Runnable {
            override fun run() {
                val s = session
                if (!going || s == null) return
                try {
                    facing(s)
                    val c = s.update().camera
                    val pose: Pose = c.displayOrientedPose
                    last = line(pose.translation, pose.rotationQuaternion, c.trackingState == TrackingState.TRACKING)
                    // One place at a time: a busy page gets the newest, never a queue of old ones.
                    main.removeCallbacks(send)
                    main.post(send)
                } catch (e: Throwable) {
                    main.post { failed(this@Run, "the camera was needed elsewhere") }
                    return
                }
                hands.post(this)
            }
        }

        private fun close() {
            try { session?.pause() } catch (e: Throwable) { }
            try { session?.close() } catch (e: Throwable) { }
            session = null
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
        }
    }
}
