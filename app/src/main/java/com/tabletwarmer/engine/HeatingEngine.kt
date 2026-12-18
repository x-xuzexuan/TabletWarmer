package com.tabletwarmer.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates balanced CPU + offscreen GPU heat paced by a configurable duty cycle [0.0, 1.0].
 */
class HeatingEngine {
    private val stateLock = Any()
    private val running = AtomicBoolean(false)
    private val dutyCycle = AtomicReference(0.0)
    private val workers = mutableListOf<Thread>()

    fun start() {
        synchronized(stateLock) {
            if (!running.compareAndSet(false, true)) return
            val cpuThreads = maxOf(2, Runtime.getRuntime().availableProcessors() - 1)
            for (i in 0 until cpuThreads) {
                val t = Thread({ runCpuLoop() }, "WarmerCpu-$i").apply {
                    priority = Thread.NORM_PRIORITY - 1
                    start()
                }
                workers.add(t)
            }
            val gpuThread = Thread({ runGpuLoop() }, "WarmerGpu").apply {
                priority = Thread.NORM_PRIORITY - 1
                start()
            }
            workers.add(gpuThread)
        }
    }

    fun setDutyCycle(value: Double) {
        dutyCycle.set(value.coerceIn(0.0, 1.0))
    }

    fun stop() {
        synchronized(stateLock) {
            if (!running.compareAndSet(true, false)) return
            dutyCycle.set(0.0)
            for (t in workers) {
                t.interrupt()
            }
            for (t in workers) {
                try {
                    t.join(500)
                } catch (_: InterruptedException) {
                }
            }
            workers.clear()
        }
    }

    private fun runCpuLoop() {
        var acc = 1.123456
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val duty = dutyCycle.get()
            if (duty <= 0.01) {
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            val sliceMs = 100L
            val workMs = (sliceMs * duty).toLong().coerceIn(1L, sliceMs)
            val endNs = System.nanoTime() + workMs * 1_000_000L
            while (System.nanoTime() < endNs && running.get()) {
                for (k in 0 until 256) {
                    acc = sin(acc + k * 0.001) * cos(acc - k * 0.002) + sqrt(kotlin.math.abs(acc) + 1.0)
                }
            }
            val sleepMs = sliceMs - workMs
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        if (acc == Double.NaN) println(acc) // prevent dead-code elimination
    }

    private fun runGpuLoop() {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                return
            }
            val config = configs[0] ?: return
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return

            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 128, EGL14.EGL_HEIGHT, 128, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, config, surfAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return

            val program = createShaderProgram()
            if (program == 0) return
            GLES20.glUseProgram(program)
            val posLoc = GLES20.glGetAttribLocation(program, "aPos")
            val timeLoc = GLES20.glGetUniformLocation(program, "uTime")
            val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            quad.position(0)
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glViewport(0, 0, 128, 128)

            var phase = 0f
            while (running.get() && !Thread.currentThread().isInterrupted) {
                val duty = dutyCycle.get()
                if (duty <= 0.01) {
                    Thread.sleep(100)
                    continue
                }
                val sliceMs = 100L
                val workMs = (sliceMs * duty).toLong().coerceIn(1L, sliceMs)
                val endNs = System.nanoTime() + workMs * 1_000_000L
                while (System.nanoTime() < endNs && running.get()) {
                    phase += 0.03f
                    GLES20.glUniform1f(timeLoc, phase)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GLES20.glFinish()
                }
                val sleepMs = sliceMs - workMs
                if (sleepMs > 0) Thread.sleep(sleepMs)
            }
        } catch (_: InterruptedException) {
            // Normal stop
        } catch (_: Throwable) {
            // Graceful fallback to CPU-only if EGL is unavailable
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun createShaderProgram(): Int {
        val vs = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uTime;
            void main() {
                float v = 0.0;
                vec2 p = vUv * 4.0;
                for (int i = 0; i < 16; i++) {
                    v += sin(p.x + uTime + float(i)) * cos(p.y - uTime * 0.7);
                    p = p * 1.05 + vec2(0.1, -0.1);
                }
                gl_FragColor = vec4(fract(v), fract(v * 0.5), 0.5, 1.0);
            }
        """.trimIndent()
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        if (vShader == 0 || fShader == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vShader)
        GLES20.glAttachShader(program, fShader)
        GLES20.glLinkProgram(program)
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }
}
