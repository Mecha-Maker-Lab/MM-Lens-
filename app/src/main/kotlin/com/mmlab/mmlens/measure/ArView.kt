package com.mmlab.mmlens.measure

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.InstantPlacementPoint
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.mmlab.mmlens.domain.P3
import com.mmlab.mmlens.domain.Pt
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/** ما يراه المستخدم في لحظة قياس. [aim] النقطة تحت العلامة، و[marks] النقاط المثبتة على الشاشة. */
data class ArState(
    val tracking: Boolean = false,
    val aim: P3? = null,
    val distance: Double = 0.0,
    /** اهتزاز النقطة تحت العلامة في الإطارات الأخيرة بالمتر. */
    val jitter: Double = 0.0,
    val points: List<P3> = emptyList(),
    val marks: List<Pt?> = emptyList(),
)

/**
 * عرض كاميرا الواقع المعزز مع نقاط القياس. الرسم هنا صورة الكاميرا فقط؛
 * النقاط والخطوط ترسمها الواجهة فوقها من [ArState].
 */
class ArView(context: Context, private val session: Session, private val onState: (ArState) -> Unit, private val onBroken: () -> Unit) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var texture = 0
    private var program = 0
    private var sized = false
    private val quad = floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = floats(FloatArray(8))
    private val anchors = mutableListOf<Anchor>()
    private var lastHit: HitResult? = null
    private val recent = ArrayDeque<P3>()
    @Volatile private var broken = false

    init {
        preserveEGLContextOnPause = true
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    /** يثبت النقطة التي تحت العلامة الآن. */
    fun mark() = queueEvent {
        try { lastHit?.createAnchor()?.let(anchors::add) } catch (_: NotTrackingException) { } catch (_: ResourceExhaustedException) { }
    }

    fun undo() = queueEvent { anchors.removeLastOrNull()?.detach() }
    fun reset() = queueEvent { anchors.forEach { it.detach() }; anchors.clear() }

    /** صورة ما يظهر الآن، دون الخطوط؛ الواجهة ترسمها فوقها. */
    fun snapshot(done: (Bitmap?) -> Unit) {
        if (width == 0 || height == 0 || !holder.surface.isValid) return done(null)
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(this, b, { r -> done(b.takeIf { r == PixelCopy.SUCCESS }) }, Handler(Looper.getMainLooper()))
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES20.glBindTexture(OES, texture)
        for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(OES, k, v)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 p;attribute vec2 t;varying vec2 v;void main(){gl_Position=p;v=t;}"))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES s;void main(){gl_FragColor=texture2D(s,v);}"))
        GLES20.glLinkProgram(program)
        session.setCameraTextureName(texture)
        sized = false
    }

    private fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        @Suppress("DEPRECATION")
        session.setDisplayGeometry(display?.rotation ?: 0, w, h)
        sized = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (!sized || broken) return
        val frame = try {
            session.update()
        } catch (_: com.google.ar.core.exceptions.SessionPausedException) {
            return
        } catch (_: CameraNotAvailableException) {
            broken = true
            post { onBroken() }
            return
        }
        if (frame.timestamp == 0L) return
        draw(frame)
        val s = state(frame)
        post { onState(s) }
    }

    private fun draw(frame: Frame) {
        if (frame.hasDisplayGeometryChanged()) {
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv)
            quad.rewind()
            uv.rewind()
        }
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(OES, texture)
        val p = GLES20.glGetAttribLocation(program, "p")
        val t = GLES20.glGetAttribLocation(program, "t")
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glEnableVertexAttribArray(p)
        GLES20.glEnableVertexAttribArray(t)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(p)
        GLES20.glDisableVertexAttribArray(t)
    }

    private fun state(frame: Frame): ArState {
        val camera = frame.camera
        val points = anchors.map { it.pose.let { p -> P3(p.tx().toDouble(), p.ty().toDouble(), p.tz().toDouble()) } }
        if (camera.trackingState != TrackingState.TRACKING) { lastHit = null; recent.clear(); return ArState(points = points, marks = points.map { null }) }
        val hit = frame.hitTest(width / 2f, height / 2f).firstOrNull { h ->
            when (val t = h.trackable) {
                is Plane -> t.isPoseInPolygon(h.hitPose)
                is DepthPoint -> true
                is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL
                is InstantPlacementPoint -> false
                else -> false
            }
        }
        lastHit = hit
        val aim = hit?.hitPose?.let { P3(it.tx().toDouble(), it.ty().toDouble(), it.tz().toDouble()) }
        if (aim == null) recent.clear() else { recent += aim; if (recent.size > 12) recent.removeFirst() }
        val view = FloatArray(16)
        val proj = FloatArray(16)
        val all = FloatArray(16)
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(proj, 0, .05f, 50f)
        Matrix.multiplyMM(all, 0, proj, 0, view, 0)
        return ArState(true, aim, hit?.distance?.toDouble() ?: 0.0, jitter(), points, points.map { project(all, it) })
    }

    /** انحراف النقطة حول متوسطها. حركة اليد البطيئة ترفعه قليلًا، وهذا مقصود: الهامش يكبر. */
    private fun jitter(): Double {
        if (recent.size < 4) return .01
        val c = P3(recent.sumOf { it.x } / recent.size, recent.sumOf { it.y } / recent.size, recent.sumOf { it.z } / recent.size)
        return sqrt(recent.sumOf { (it - c).length.let { d -> d * d } } / recent.size).coerceAtMost(.05)
    }

    /** مكان نقطة من العالم على الشاشة (0..1)، أو null إن كانت خلف الكاميرا. */
    private fun project(m: FloatArray, p: P3): Pt? {
        val o = FloatArray(4)
        Matrix.multiplyMV(o, 0, m, 0, floatArrayOf(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), 1f), 0)
        return if (o[3] <= .01f) null else Pt((o[0] / o[3] + 1) / 2, (1 - o[1] / o[3]) / 2)
    }

    private companion object {
        const val OES = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        fun floats(a: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); rewind() }
    }
}

/** إعداد الجلسة: أسطح أفقية وعمودية، والعمق إن دعمه الهاتف لقياس أدق على غير الأسطح المستوية. */
fun arSession(context: Context): Session = Session(context).apply {
    configure(Config(this).apply {
        planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
        focusMode = Config.FocusMode.AUTO
        updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        lightEstimationMode = Config.LightEstimationMode.DISABLED
        if (isDepthModeSupported(Config.DepthMode.AUTOMATIC)) depthMode = Config.DepthMode.AUTOMATIC
    })
}
