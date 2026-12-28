package com.livinggradients.wallpaper

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Everything the shader needs to know for one frame; see gradient.frag. */
internal class Look {
    var shape = 0
    var surface = 0
    var oldShape = 0
    var oldSurface = 0

    /** 0 = the old shape and surface, 1 = the new ones. */
    var fade = 1f
    var phase = 8f
    var shift = 0f
    var size = 1f
    var texture = 1f
    var pattern = 1f
    val palette = FloatArray(15)

    /** Takes over the amounts and colors, but not the shape and surface, which need a fade. */
    fun set(style: Style) {
        size = 2f.pow((style.size - 50) / 45f)
        texture = style.texture / 50f
        pattern = 2f.pow((style.pattern - 50) / 30f)
        style.colors.forEachIndexed { i, color -> OkLab.fromArgb(color).copyInto(palette, i * 3) }
    }
}

/** Draws assets/gradient.frag. GL thread only. */
internal class GradientRenderer(private val assets: AssetManager) {
    /** One triangle big enough to cover the whole screen. */
    private val triangle: FloatBuffer = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f))
        position(0)
    }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null

    /** One small program per shape and surface, built the first time it is needed. */
    private val programs = HashMap<Int, Program>()
    private val source by lazy { assets.open("gradient.frag").use { it.readBytes() }.decodeToString() }

    /** Used only on screens sharper than [MAX_SHORT_SIDE]. */
    private var shrunk: Buffer? = null

    fun draw(holder: SurfaceHolder, width: Int, height: Int, density: Float, look: Look) {
        if (context == EGL14.EGL_NO_CONTEXT) createContext()
        if (surface == EGL14.EGL_NO_SURFACE) {
            surface = EGL14.eglCreateWindowSurface(display, config, holder.surface, intArrayOf(EGL14.EGL_NONE), 0)
                ?: EGL14.EGL_NO_SURFACE
            checkEgl(surface != EGL14.EGL_NO_SURFACE, "eglCreateWindowSurface")
        }
        checkEgl(EGL14.eglMakeCurrent(display, surface, surface, context), "eglMakeCurrent")
        GLES30.glDisable(GLES30.GL_DITHER)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, triangle)

        val scale = min(1f, MAX_SHORT_SIDE / min(width, height).toFloat())
        if (scale == 1f) {
            shrunk?.delete()
            shrunk = null
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            paint(width, height, density, look)
        } else {
            val w = max(1, (width * scale).roundToInt())
            val h = max(1, (height * scale).roundToInt())
            val buffer = shrunk?.takeIf { it.width == w && it.height == h }
                ?: run { shrunk?.delete(); Buffer(w, h).also { shrunk = it } }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, buffer.id)
            paint(w, h, density * scale, look)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
            GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
        }
        checkEgl(EGL14.eglSwapBuffers(display, surface), "eglSwapBuffers")
    }

    /** Draws a small still picture. Call only after a successful [draw], which leaves the context ready. */
    fun preview(width: Int, height: Int, unit: Float, look: Look): Bitmap {
        val buffer = Buffer(width, height)
        try {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, buffer.id)
            paint(width, height, unit, look)
            val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val upsideDown = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            upsideDown.copyPixelsFromBuffer(pixels)
            val flip = Matrix().apply { setScale(1f, -1f) }
            return Bitmap.createBitmap(upsideDown, 0, 0, width, height, flip, false)
        } finally {
            buffer.delete()
        }
    }

    private fun paint(width: Int, height: Int, unit: Float, look: Look) {
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_BLEND)
        if (look.fade < 1f) {
            layer(look.oldShape, look.oldSurface, 1f, width, height, unit, look)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            )
        }
        layer(look.shape, look.surface, look.fade, width, height, unit, look)
    }

    private fun layer(shape: Int, surface: Int, alpha: Float, width: Int, height: Int, unit: Float, look: Look) {
        val program = programs.getOrPut(shape * Style.SURFACES + surface) {
            Program("#version 300 es\n#define SHAPE $shape\n#define SURFACE $surface\n$source")
        }
        GLES30.glUseProgram(program.id)
        GLES30.glUniform2f(program["u_res"], width.toFloat(), height.toFloat())
        GLES30.glUniform1f(program["u_unit"], unit * look.pattern)
        GLES30.glUniform1f(program["u_pattern"], look.pattern)
        GLES30.glUniform1f(program["u_phase"], look.phase)
        GLES30.glUniform1f(program["u_size"], look.size)
        GLES30.glUniform1f(program["u_tex"], look.texture)
        GLES30.glUniform1f(program["u_shift"], look.shift)
        GLES30.glUniform1f(program["u_alpha"], alpha)
        GLES30.glUniform3fv(program["u_pal"], 5, look.palette, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** Drops the window surface but keeps the context and programs. */
    fun releaseSurface() {
        if (surface == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE
    }

    /** Drops everything; the next draw() rebuilds it. */
    fun release() {
        releaseSurface()
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        context = EGL14.EGL_NO_CONTEXT
        // The display is shared by every engine in this process, so it is not terminated here.
        EGL14.eglReleaseThread()
        programs.clear()
        shrunk = null
    }

    private fun createContext() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        checkEgl(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize")
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        checkEgl(EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0) && count[0] > 0, "eglChooseConfig")
        config = found[0]
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        ) ?: EGL14.EGL_NO_CONTEXT
        checkEgl(context != EGL14.EGL_NO_CONTEXT, "eglCreateContext")
    }

    private fun checkEgl(ok: Boolean, what: String) {
        if (!ok) throw RuntimeException("$what failed, EGL error 0x${Integer.toHexString(EGL14.eglGetError())}")
    }

    /** An off-screen picture to draw into. */
    private class Buffer(val width: Int, val height: Int) {
        val id: Int
        private val color: Int

        init {
            val name = IntArray(1)
            GLES30.glGenRenderbuffers(1, name, 0)
            color = name[0]
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, color)
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, width, height)
            GLES30.glGenFramebuffers(1, name, 0)
            id = name[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id)
            GLES30.glFramebufferRenderbuffer(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, color,
            )
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) throw RuntimeException("Framebuffer: $status")
        }

        fun delete() {
            GLES30.glDeleteFramebuffers(1, intArrayOf(id), 0)
            GLES30.glDeleteRenderbuffers(1, intArrayOf(color), 0)
        }
    }

    /** A compiled shader pair. program["u_name"] is the location of that uniform. */
    private class Program(fragment: String) {
        val id: Int = GLES30.glCreateProgram()
        private val locations = HashMap<String, Int>()

        init {
            val shaders = listOf(compile(GLES30.GL_VERTEX_SHADER, VERTEX), compile(GLES30.GL_FRAGMENT_SHADER, fragment))
            shaders.forEach { GLES30.glAttachShader(id, it) }
            GLES30.glLinkProgram(id)
            shaders.forEach { GLES30.glDeleteShader(it) } // freed together with the program
            val ok = IntArray(1)
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("Link: ${GLES30.glGetProgramInfoLog(id)}")
        }

        operator fun get(name: String): Int = locations.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("Shader: ${GLES30.glGetShaderInfoLog(shader)}")
            return shader
        }
    }

    private companion object {
        /** Longest short side to draw at; sharper screens get it scaled up. Lower = less battery, softer image. */
        const val MAX_SHORT_SIDE = 1080

        const val VERTEX = "#version 300 es\nlayout(location = 0) in vec2 a_pos;\n" +
            "void main() { gl_Position = vec4(a_pos, 0.0, 1.0); }"
    }
}
