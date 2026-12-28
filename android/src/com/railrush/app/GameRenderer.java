package com.railrush.app;

import android.opengl.GLES30;
import android.opengl.GLSurfaceView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * OpenGL ES 3.0 Gouraud triangle renderer for Rail Rush.
 * Reads RenderTri (40B) and AudioCue (16B) directly from Blood's native C-ABI buffers.
 */
public final class GameRenderer implements GLSurfaceView.Renderer {
    public interface HudListener {
        void onHudUpdate(NativeBridge.HudSnapshot hud);
    }

    private static final int MAX_TRIS = 4096;
    private static final int MAX_AUDIO = 64;
    private static final int FLOATS_PER_VERT = 6; // x, y, r, g, b, a
    private static final int STRIDE_BYTES = FLOATS_PER_VERT * 4;

    private static final String VERT_SRC =
            "#version 300 es\n"
          + "layout(location = 0) in vec2 aPos;\n"
          + "layout(location = 1) in vec4 aColor;\n"
          + "uniform vec2 uViewport;\n"
          + "out vec4 vColor;\n"
          + "void main() {\n"
          + "    float ndcX = (aPos.x / uViewport.x) * 2.0 - 1.0;\n"
          + "    float ndcY = 1.0 - (aPos.y / uViewport.y) * 2.0;\n"
          + "    gl_Position = vec4(ndcX, ndcY, 0.0, 1.0);\n"
          + "    vColor = aColor;\n"
          + "}\n";

    private static final String FRAG_SRC =
            "#version 300 es\n"
          + "precision mediump float;\n"
          + "in vec4 vColor;\n"
          + "out vec4 fragColor;\n"
          + "void main() {\n"
          + "    fragColor = vColor;\n"
          + "}\n";

    private final Object handleLock;
    private long nativeHandle;
    private final AudioSynth audioSynth;
    private final HudListener hudListener;

    private final ByteBuffer triBuf;
    private final ByteBuffer audioBuf;
    private final ByteBuffer hudBuf;
    private final FloatBuffer vertexBuf;
    private final float[] stagingVerts;
    private final NativeBridge.HudSnapshot scratchHud = new NativeBridge.HudSnapshot();

    private int programId = 0;
    private int uViewportLoc = -1;
    private float viewportW = 1080f;
    private float viewportH = 1920f;
    private long lastFrameNs = 0L;
    private long lastHudDispatchNs = 0L;
    private int lastScreen = -1;

    public GameRenderer(
            Object handleLock,
            long nativeHandle,
            AudioSynth audioSynth,
            HudListener hudListener
    ) {
        this.handleLock = handleLock;
        this.nativeHandle = nativeHandle;
        this.audioSynth = audioSynth;
        this.hudListener = hudListener;

        this.triBuf = ByteBuffer.allocateDirect(MAX_TRIS * NativeBridge.RENDER_TRI_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        this.audioBuf = ByteBuffer.allocateDirect(MAX_AUDIO * NativeBridge.AUDIO_CUE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        this.hudBuf = ByteBuffer.allocateDirect(NativeBridge.HUD_STATE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        int maxFloats = MAX_TRIS * 3 * FLOATS_PER_VERT;
        this.vertexBuf = ByteBuffer.allocateDirect(maxFloats * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        this.stagingVerts = new float[maxFloats];
    }

    public void clearHandle() {
        synchronized (handleLock) {
            nativeHandle = 0L;
        }
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES30.glClearColor(0.055f, 0.071f, 0.125f, 1.0f);
        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);

        int vs = compileShader(GLES30.GL_VERTEX_SHADER, VERT_SRC);
        int fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAG_SRC);
        programId = GLES30.glCreateProgram();
        GLES30.glAttachShader(programId, vs);
        GLES30.glAttachShader(programId, fs);
        GLES30.glLinkProgram(programId);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);

        uViewportLoc = GLES30.glGetUniformLocation(programId, "uViewport");
        lastFrameNs = System.nanoTime();
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewportW = Math.max(1, width);
        viewportH = Math.max(1, height);
        GLES30.glViewport(0, 0, width, height);
        synchronized (handleLock) {
            if (nativeHandle != 0L) {
                NativeBridge.nativeSetViewport(nativeHandle, viewportW, viewportH);
            }
        }
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? (1.0f / 60.0f) : ((now - lastFrameNs) * 1e-9f);
        lastFrameNs = now;
        if (dt < 0.001f) dt = 0.001f;
        if (dt > 0.05f) dt = 0.05f;

        int copiedTris;
        int copiedAudio;
        boolean hudOk;

        synchronized (handleLock) {
            if (nativeHandle == 0L) {
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                return;
            }
            NativeBridge.nativeStep(nativeHandle, dt);
            copiedTris = NativeBridge.nativeCopyTris(nativeHandle, triBuf, MAX_TRIS);
            copiedAudio = NativeBridge.nativeCopyAudio(nativeHandle, audioBuf, MAX_AUDIO);
            hudOk = NativeBridge.nativeHud(nativeHandle, hudBuf) != 0;
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);

        if (copiedTris > 0 && programId != 0) {
            int count = Math.min(copiedTris, MAX_TRIS);
            int dst = 0;
            final float inv255 = 1.0f / 255.0f;

            for (int i = 0; i < count; i++) {
                int base = i * NativeBridge.RENDER_TRI_BYTES;
                float ax = triBuf.getFloat(base);
                float ay = triBuf.getFloat(base + 4);
                float bx = triBuf.getFloat(base + 8);
                float by = triBuf.getFloat(base + 12);
                float cx = triBuf.getFloat(base + 16);
                float cy = triBuf.getFloat(base + 20);
                int ca = triBuf.getInt(base + 24);
                int cb = triBuf.getInt(base + 28);
                int cc = triBuf.getInt(base + 32);

                stagingVerts[dst++] = ax;
                stagingVerts[dst++] = ay;
                stagingVerts[dst++] = ((ca >> 16) & 0xFF) * inv255;
                stagingVerts[dst++] = ((ca >> 8) & 0xFF) * inv255;
                stagingVerts[dst++] = (ca & 0xFF) * inv255;
                stagingVerts[dst++] = ((ca >>> 24) & 0xFF) * inv255;

                stagingVerts[dst++] = bx;
                stagingVerts[dst++] = by;
                stagingVerts[dst++] = ((cb >> 16) & 0xFF) * inv255;
                stagingVerts[dst++] = ((cb >> 8) & 0xFF) * inv255;
                stagingVerts[dst++] = (cb & 0xFF) * inv255;
                stagingVerts[dst++] = ((cb >>> 24) & 0xFF) * inv255;

                stagingVerts[dst++] = cx;
                stagingVerts[dst++] = cy;
                stagingVerts[dst++] = ((cc >> 16) & 0xFF) * inv255;
                stagingVerts[dst++] = ((cc >> 8) & 0xFF) * inv255;
                stagingVerts[dst++] = (cc & 0xFF) * inv255;
                stagingVerts[dst++] = ((cc >>> 24) & 0xFF) * inv255;
            }

            vertexBuf.position(0);
            vertexBuf.put(stagingVerts, 0, dst);

            GLES30.glUseProgram(programId);
            GLES30.glUniform2f(uViewportLoc, viewportW, viewportH);

            vertexBuf.position(0);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, STRIDE_BYTES, vertexBuf);

            vertexBuf.position(2);
            GLES30.glEnableVertexAttribArray(1);
            GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, STRIDE_BYTES, vertexBuf);

            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, count * 3);

            GLES30.glDisableVertexAttribArray(0);
            GLES30.glDisableVertexAttribArray(1);
        }

        if (copiedAudio > 0 && audioSynth != null) {
            int nCues = Math.min(copiedAudio, MAX_AUDIO);
            for (int i = 0; i < nCues; i++) {
                int base = i * NativeBridge.AUDIO_CUE_BYTES;
                int kind = audioBuf.getInt(base);
                int pitchStep = audioBuf.getInt(base + 4);
                float volume = audioBuf.getFloat(base + 8);
                float pan = audioBuf.getFloat(base + 12);
                audioSynth.trigger(kind, pitchStep, volume, pan);
            }
        }

        if (hudOk && hudListener != null) {
            scratchHud.readFrom(hudBuf);
            if (audioSynth != null) {
                audioSynth.setEnabled(scratchHud.sfxEnabled != 0);
            }
            boolean screenChanged = scratchHud.screen != lastScreen;
            if (screenChanged || (now - lastHudDispatchNs) >= 50_000_000L) {
                lastScreen = scratchHud.screen;
                lastHudDispatchNs = now;
                hudListener.onHudUpdate(scratchHud.copy());
            }
        }
    }

    private static int compileShader(int type, String src) {
        int shader = GLES30.glCreateShader(type);
        GLES30.glShaderSource(shader, src);
        GLES30.glCompileShader(shader);
        return shader;
    }
}
