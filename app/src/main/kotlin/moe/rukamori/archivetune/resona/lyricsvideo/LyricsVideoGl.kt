/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Puts pictures with exact time stamps into the video encoder: the moving background and the text
 * layer on top of it. All calls have to come from the thread that created it.
 */
internal class LyricsVideoGl(surface: Surface, private val width: Int, private val height: Int, background: Bitmap) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var backgroundTexture = 0
    private var textTexture = 0
    private var textReady = false
    private val corners = buffer(floatArrayOf(-1f, 1f, -1f, -1f, 1f, 1f, 1f, -1f))

    /** A picture's first row is its top, and so is the texture's first row. */
    private val whole = buffer(floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f))
    private val part = buffer(FloatArray(8))

    init {
        try {
            val version = IntArray(2)
            ensure(EGL14.eglInitialize(display, version, 0, version, 1), "initialize")
            val wanted = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            ensure(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0, "config")
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            ensure(context != EGL14.EGL_NO_CONTEXT, "context")
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            ensure(window != EGL14.EGL_NO_SURFACE, "surface")
            ensure(EGL14.eglMakeCurrent(display, window, window, context), "current")
            setUpProgram()
            backgroundTexture = texture()
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, background, 0)
            textTexture = texture()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    fun draw(text: Bitmap, view: LyricsVideoPainter.BackgroundView, timeNs: Long) {
        GLES20.glViewport(0, 0, width, height)
        val half = 0.5f / view.zoom
        val (left, right) = view.centerX - half to view.centerX + half
        val (top, bottom) = view.centerY - half to view.centerY + half
        part.clear()
        part.put(floatArrayOf(left, top, left, bottom, right, top, right, bottom)).position(0)
        GLES20.glDisable(GLES20.GL_BLEND)
        quad(backgroundTexture, part)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textTexture)
        if (textReady) {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, text)
        } else {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, text, 0)
            textReady = true
        }
        GLES20.glEnable(GLES20.GL_BLEND)
        // Android's pictures already carry their colours multiplied by the opacity.
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        quad(textTexture, whole)
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) throw IOException("OpenGL error $error")

        EGLExt.eglPresentationTimeANDROID(display, window, timeNs)
        ensure(EGL14.eglSwapBuffers(display, window), "swap")
    }

    private fun quad(texture: Int, coordinates: FloatBuffer) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glVertexAttribPointer(POSITION, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glVertexAttribPointer(COORDINATE, 2, GLES20.GL_FLOAT, false, 0, coordinates)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun texture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun setUpProgram() {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glBindAttribLocation(program, POSITION, "position")
        GLES20.glBindAttribLocation(program, COORDINATE, "coordinate")
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) throw IOException("OpenGL program: ${GLES20.glGetProgramInfoLog(program)}")
        GLES20.glUseProgram(program)
        GLES20.glEnableVertexAttribArray(POSITION)
        GLES20.glEnableVertexAttribArray(COORDINATE)
    }

    private fun shader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) throw IOException("OpenGL shader: ${GLES20.glGetShaderInfoLog(shader)}")
        return shader
    }

    private fun ensure(ok: Boolean, step: String) {
        if (!ok) throw IOException("EGL $step: ${EGL14.eglGetError()}")
    }

    /** The display itself is shared with the app's own drawing, so it is not terminated. */
    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        window = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val POSITION = 0
        const val COORDINATE = 1

        const val VERTEX = """
            attribute vec4 position;
            attribute vec2 coordinate;
            varying vec2 place;
            void main() {
                gl_Position = position;
                place = coordinate;
            }
        """

        const val FRAGMENT = """
            precision highp float;
            varying vec2 place;
            uniform sampler2D picture;
            void main() {
                gl_FragColor = texture2D(picture, place);
            }
        """

        fun buffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(values)
                position(0)
            }
    }
}
