package com.railrush.app;

import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Hardware-Z-buffered curved-world OpenGL ES 3.0 renderer for Rail Rush.
 * Consumes zero-copy SceneHeader (156B), SceneItem (48B), AudioCue (16B),
 * and HudState (252B) snapshots directly from libsubway_android.so (Blood core).
 */
public final class GameRenderer implements GLSurfaceView.Renderer {
    public interface HudListener {
        void onHudUpdate(NativeBridge.HudSnapshot hud);
    }

    private static final int MAX_SCENE_ITEMS = 1024;
    private static final int MAX_AUDIO = 64;
    private static final float LANE_WIDTH = 20.0f;
    private static final float START_SPEED = 140.0f;
    private static final float MAX_SPEED = 250.0f;
    private static final float SWOOP_TIME = 0.45f;
    private static final float PI = 3.14159265f;
    private static final float TWO_PI = 6.2831853f;
    private static final float RAD_TO_DEG = 180.0f / PI;

    // -------------------------------------------------------------------------
    // GLSL ES 3.00 Shaders
    // -------------------------------------------------------------------------

    private static final String SKY_VERT_SRC =
            "#version 300 es\n"
          + "out vec2 vUv;\n"
          + "void main() {\n"
          + "    vec2 pos;\n"
          + "    if (gl_VertexID == 0) pos = vec2(-1.0, -1.0);\n"
          + "    else if (gl_VertexID == 1) pos = vec2(3.0, -1.0);\n"
          + "    else pos = vec2(-1.0, 3.0);\n"
          + "    vUv = pos * 0.5 + 0.5;\n"
          + "    gl_Position = vec4(pos, 0.9999, 1.0);\n"
          + "}\n";

    private static final String SKY_FRAG_SRC =
            "#version 300 es\n"
          + "precision highp float;\n"
          + "in vec2 vUv;\n"
          + "uniform vec3 uZenith;\n"
          + "uniform vec3 uMidSky;\n"
          + "uniform vec3 uHorizon;\n"
          + "uniform vec3 uGroundFill;\n"
          + "uniform vec3 uSunColor;\n"
          + "uniform vec2 uSunPos;\n"
          + "uniform float uHorizonY;\n"
          + "uniform float uAspect;\n"
          + "uniform float uStarAlpha;\n"
          + "uniform float uTime;\n"
          + "out vec4 fragColor;\n"
          + "float hash21(vec2 p) {\n"
          + "    p = fract(p * vec2(123.34, 456.21));\n"
          + "    p += dot(p, p + 45.32);\n"
          + "    return fract(p.x * p.y);\n"
          + "}\n"
          + "void main() {\n"
          + "    vec3 col;\n"
          + "    if (vUv.y >= uHorizonY) {\n"
          + "        float t = clamp((vUv.y - uHorizonY) / max(0.05, 1.0 - uHorizonY), 0.0, 1.0);\n"
          + "        vec3 lowMid = mix(uHorizon, uMidSky, smoothstep(0.0, 0.42, t));\n"
          + "        col = mix(lowMid, uZenith, smoothstep(0.32, 1.0, t));\n"
          + "    } else {\n"
          + "        float t = clamp((uHorizonY - vUv.y) / max(0.05, uHorizonY), 0.0, 1.0);\n"
          + "        col = mix(uHorizon, uGroundFill, smoothstep(0.0, 0.55, t));\n"
          + "    }\n"
          + "    vec2 delta = vUv - uSunPos;\n"
          + "    delta.x *= uAspect;\n"
          + "    float dist = length(delta);\n"
          + "    float halo = exp(-dist * 4.5) * 0.48 + exp(-dist * 14.0) * 0.55;\n"
          + "    float disc = smoothstep(0.068, 0.044, dist);\n"
          + "    col += uSunColor * halo * smoothstep(uHorizonY - 0.12, uHorizonY + 0.08, vUv.y);\n"
          + "    col = mix(col, vec3(1.0, 0.99, 0.94), disc * 0.92);\n"
          + "    if (uStarAlpha > 0.01 && vUv.y > uHorizonY + 0.06) {\n"
          + "        vec2 grid = floor(vUv * vec2(52.0 * uAspect, 52.0));\n"
          + "        float h = hash21(grid);\n"
          + "        if (h > 0.965) {\n"
          + "            vec2 cell = fract(vUv * vec2(52.0 * uAspect, 52.0)) - 0.5;\n"
          + "            float twinkle = 0.65 + 0.35 * sin(uTime * 3.0 + h * 90.0);\n"
          + "            float s = smoothstep(0.24, 0.02, length(cell)) * twinkle * uStarAlpha;\n"
          + "            col += vec3(0.95, 0.97, 1.0) * s;\n"
          + "        }\n"
          + "    }\n"
          + "    fragColor = vec4(col, 1.0);\n"
          + "}\n";

    private static final String WORLD_VERT_SRC =
            "#version 300 es\n"
          + "precision highp float;\n"
          + "layout(location = 0) in vec3 aPos;\n"
          + "layout(location = 1) in vec3 aNormal;\n"
          + "uniform mat4 uModel;\n"
          + "uniform mat3 uNormalMat;\n"
          + "uniform mat4 uVP;\n"
          + "uniform vec3 uCamPos;\n"
          + "uniform vec2 uBend;\n"
          + "uniform float uApplyBend;\n"
          + "out vec3 vWorldPos;\n"
          + "out vec3 vWorldNormal;\n"
          + "out float vFogDist;\n"
          + "void main() {\n"
          + "    vec4 wp = uModel * vec4(aPos, 1.0);\n"
          + "    float d = max(0.0, wp.z - uCamPos.z);\n"
          + "    if (uApplyBend > 0.5) {\n"
          + "        wp.x += uBend.x * d * d;\n"
          + "        wp.y += uBend.y * d * d;\n"
          + "    }\n"
          + "    vWorldPos = wp.xyz;\n"
          + "    vWorldNormal = normalize(uNormalMat * aNormal);\n"
          + "    vFogDist = d;\n"
          + "    gl_Position = uVP * wp;\n"
          + "}\n";

    private static final String WORLD_FRAG_SRC =
            "#version 300 es\n"
          + "precision highp float;\n"
          + "in vec3 vWorldPos;\n"
          + "in vec3 vWorldNormal;\n"
          + "in float vFogDist;\n"
          + "uniform vec3 uCamPos;\n"
          + "uniform vec4 uColor;\n"
          + "uniform float uSpecStrength;\n"
          + "uniform float uEmissive;\n"
          + "uniform vec3 uSunDir;\n"
          + "uniform vec3 uSunColor;\n"
          + "uniform vec3 uSkyColor;\n"
          + "uniform vec3 uGroundColor;\n"
          + "uniform vec3 uFogColor;\n"
          + "uniform vec2 uFogRange;\n"
          + "out vec4 fragColor;\n"
          + "void main() {\n"
          + "    vec3 N = normalize(vWorldNormal);\n"
          + "    vec3 V = normalize(uCamPos - vWorldPos);\n"
          + "    float ndl = dot(N, uSunDir);\n"
          + "    float wrapDiff = max((ndl + 0.36) / 1.36, 0.0);\n"
          + "    float hemi = clamp(N.y * 0.5 + 0.5, 0.0, 1.0);\n"
          + "    vec3 ambient = mix(uGroundColor, uSkyColor, hemi) * 0.52;\n"
          + "    vec3 direct = uSunColor * (0.20 + 0.80 * wrapDiff) * 0.78;\n"
          + "    vec3 H = normalize(uSunDir + V);\n"
          + "    float spec = pow(max(dot(N, H), 0.0), 30.0) * uSpecStrength;\n"
          + "    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 3.0);\n"
          + "    vec3 rim = mix(uSkyColor, uSunColor, 0.55) * fresnel * 0.38;\n"
          + "    vec3 lit = uColor.rgb * (ambient + direct) + uSunColor * spec + rim;\n"
          + "    vec3 shaded = mix(lit, uColor.rgb * 1.18, clamp(uEmissive, 0.0, 1.0));\n"
          + "    float fogT = clamp((vFogDist - uFogRange.x) / max(1.0, uFogRange.y - uFogRange.x), 0.0, 1.0);\n"
          + "    fogT = fogT * fogT * (3.0 - 2.0 * fogT);\n"
          + "    vec3 finalCol = mix(shaded, uFogColor, fogT);\n"
          + "    fragColor = vec4(finalCol, uColor.a);\n"
          + "}\n";

    private static final String FLASH_VERT_SRC =
            "#version 300 es\n"
          + "void main() {\n"
          + "    vec2 pos;\n"
          + "    if (gl_VertexID == 0) pos = vec2(-1.0, -1.0);\n"
          + "    else if (gl_VertexID == 1) pos = vec2(3.0, -1.0);\n"
          + "    else pos = vec2(-1.0, 3.0);\n"
          + "    gl_Position = vec4(pos, 0.0, 1.0);\n"
          + "}\n";

    private static final String FLASH_FRAG_SRC =
            "#version 300 es\n"
          + "precision mediump float;\n"
          + "uniform vec4 uFlashColor;\n"
          + "out vec4 fragColor;\n"
          + "void main() {\n"
          + "    fragColor = uFlashColor;\n"
          + "}\n";

    // -------------------------------------------------------------------------
    // Palette & Outfit Definitions (6 Cities, 8 Runners, 8 Boards, 5 Liveries)
    // -------------------------------------------------------------------------

    private static final class CityTheme {
        final int zenith;
        final int midSky;
        final int horizon;
        final int sun;
        final int ground;
        final int ballast;
        final int sleeper;
        final int rail;
        final int wall;
        final int wallTrim;
        final int leaf;
        final int leafLit;
        final int roof;
        final int windowLit;
        final int lamp;
        final int[] buildings;
        final float fogStart;
        final float fogEnd;
        final float starAlpha;
        final float cloudAlpha;

        CityTheme(
                int zenith, int midSky, int horizon, int sun,
                int ground, int ballast, int sleeper, int rail,
                int wall, int wallTrim, int leaf, int leafLit,
                int roof, int windowLit, int lamp, int[] buildings,
                float fogStart, float fogEnd, float starAlpha, float cloudAlpha
        ) {
            this.zenith = zenith;
            this.midSky = midSky;
            this.horizon = horizon;
            this.sun = sun;
            this.ground = ground;
            this.ballast = ballast;
            this.sleeper = sleeper;
            this.rail = rail;
            this.wall = wall;
            this.wallTrim = wallTrim;
            this.leaf = leaf;
            this.leafLit = leafLit;
            this.roof = roof;
            this.windowLit = windowLit;
            this.lamp = lamp;
            this.buildings = buildings;
            this.fogStart = fogStart;
            this.fogEnd = fogEnd;
            this.starAlpha = starAlpha;
            this.cloudAlpha = cloudAlpha;
        }
    }

    private static final CityTheme[] CITIES = {
            // 0: Sunny Yard — bright sunlit blue daytime sky, fluffy clouds, warm terracotta & green trees
            new CityTheme(
                    0xFF1498E0, 0xFF66D6F4, 0xFFFFF2D6, 0xFFFFF7C2,
                    0xFFE7C88D, 0xFFB89E8B, 0xFF6F4B3C, 0xFFEAF2F5,
                    0xFFD87A56, 0xFFFFF2DC, 0xFF2FA85A, 0xFF8BE55A,
                    0xFFD95B38, 0xFF4CA8D8, 0xFFFFDE64,
                    new int[] { 0xFFFFF1D6, 0xFFFFBF84, 0xFFA2E0CB, 0xFFFFDF78 },
                    380.0f, 860.0f, 0.0f, 1.0f
            ),
            // 1: Starfall Junction — violet nebula & starfield
            new CityTheme(
                    0xFF1F166E, 0xFF7D4AE8, 0xFFD9AEFF, 0xFFFFF0B8,
                    0xFF735AC4, 0xFF4D3A8E, 0xFF2D1E5E, 0xFFCFF8FF,
                    0xFF6342BA, 0xFF7AF5EE, 0xFF22B0A8, 0xFF7FF5DA,
                    0xFF3A288C, 0xFFFFEF94, 0xFF8CFFF4,
                    new int[] { 0xFF8A68EB, 0xFF5A78EE, 0xFFD284EB, 0xFF57BEE0 },
                    350.0f, 820.0f, 0.95f, 0.25f
            ),
            // 2: Ember Foundry — fiery sunset crimson & warm bronze
            new CityTheme(
                    0xFFB83222, 0xFFFF863E, 0xFFFFD392, 0xFFFFF2A8,
                    0xFFCC7C4E, 0xFF70423B, 0xFF432328, 0xFFFFE2AD,
                    0xFF9C3E34, 0xFFFFBE44, 0xFFD4921E, 0xFFFFD85C,
                    0xFF632B3A, 0xFFFFDF74, 0xFFFFC838,
                    new int[] { 0xFFCF6446, 0xFFE49450, 0xFFB04A49, 0xFFECA86C },
                    350.0f, 820.0f, 0.0f, 0.55f
            ),
            // 3: Overgrowth Line — emerald botanical subway
            new CityTheme(
                    0xFF0E9680, 0xFF72DFB0, 0xFFE0FFD2, 0xFFFFFBC8,
                    0xFF83BB62, 0xFF627550, 0xFF47462E, 0xFFE6FFEF,
                    0xFF479164, 0xFFE0F5AA, 0xFF1B9646, 0xFF8AE656,
                    0xFF2C7760, 0xFFD4FFEC, 0xFFFFEE94,
                    new int[] { 0xFFE6F0CA, 0xFF97D49E, 0xFFCCE084, 0xFF76BFA9 },
                    350.0f, 820.0f, 0.0f, 0.9f
            ),
            // 4: Cobalt Terminus — crisp alpine frost & snow
            new CityTheme(
                    0xFF1452C8, 0xFF66B0FF, 0xFFE2F4FF, 0xFFFFFFFF,
                    0xFFD0E4FA, 0xFF7A94C0, 0xFF394E7E, 0xFFFFFFFF,
                    0xFF4B7ED4, 0xFFFFFFFF, 0xFF268884, 0xFFD4FAFF,
                    0xFFF2FAFF, 0xFFFFDC80, 0xFFFFDE86,
                    new int[] { 0xFF80B2F2, 0xFFC5DEFF, 0xFF6A8EDB, 0xFFA2D8EB },
                    360.0f, 830.0f, 0.25f, 0.85f
            ),
            // 5: Duskbell Crossing — rose-violet lantern twilight
            new CityTheme(
                    0xFF5D4EC4, 0xFFF092AE, 0xFFFFD5C4, 0xFFFFE292,
                    0xFFD2A1AC, 0xFF826486, 0xFF503B64, 0xFFFFEED4,
                    0xFF925894, 0xFFFFD684, 0xFF59985C, 0xFFD0E274,
                    0xFF65458A, 0xFFFFE284, 0xFFFFC066,
                    new int[] { 0xFFF0BAA2, 0xFFC294CE, 0xFFFFD8A8, 0xFFE08694 },
                    350.0f, 820.0f, 0.45f, 0.65f
            )
    };

    private static final class RunnerStyle {
        final int hoodie;
        final int accent;
        final int cap;
        final int pants;
        final int shoes;
        final int backpack;
        final int skin;
        final int hair;

        RunnerStyle(int hoodie, int accent, int cap, int pants, int shoes, int backpack, int skin, int hair) {
            this.hoodie = hoodie;
            this.accent = accent;
            this.cap = cap;
            this.pants = pants;
            this.shoes = shoes;
            this.backpack = backpack;
            this.skin = skin;
            this.hair = hair;
        }
    }

    private static final RunnerStyle[] RUNNERS = {
            new RunnerStyle(0xFF2288E8, 0xFFFFD032, 0xFFE83A3A, 0xFF264A7A, 0xFFE04836, 0xFFFF8824, 0xFFDE9B6E, 0xFF4B2518), // Dash
            new RunnerStyle(0xFF18B8B0, 0xFFFFE9B8, 0xFFFF5A7A, 0xFF583470, 0xFFFF8A3C, 0xFF2C6BE0, 0xFFFFCFA5, 0xFFD86826), // Nova
            new RunnerStyle(0xFFFF4D7E, 0xFFFFF0B8, 0xFF24D8D2, 0xFF2B488A, 0xFF2AB8A0, 0xFFFFC82E, 0xFFE2A273, 0xFF2A2040), // Volt
            new RunnerStyle(0xFF8B5FE0, 0xFFFFD54A, 0xFF26B87A, 0xFF226A68, 0xFFEF5B4C, 0xFFFF9A2E, 0xFF945A3C, 0xFFEFE4D0), // Jade
            new RunnerStyle(0xFF84CA2A, 0xFF1D5F86, 0xFFFF6E24, 0xFF7A4026, 0xFFFFD23F, 0xFFE03850, 0xFFF0B98A, 0xFF23314F), // Blaze
            new RunnerStyle(0xFFFF7A22, 0xFF3B2C78, 0xFF2FA36B, 0xFFE5D4AE, 0xFF289662, 0xFF3E7EF0, 0xFF78462C, 0xFF1F1A28), // Echo
            new RunnerStyle(0xFF3882F2, 0xFFFF9AB0, 0xFFFFC62E, 0xFFA83652, 0xFFFFF1D6, 0xFF964CF2, 0xFFFFD9B8, 0xFFB8452F), // Pixel
            new RunnerStyle(0xFFF6F2E8, 0xFFE8384F, 0xFF1E8884, 0xFF263450, 0xFFE8384F, 0xFFFFC832, 0xFFB97750, 0xFFD79BE8)  // Apex
    };

    private static final int[] BOARD_MAIN_COLORS = {
            0xFFFF6826, 0xFF1BE3DF, 0xFFFF4782, 0xFFA16BFF,
            0xFFB0F226, 0xFFFFC734, 0xFF3179FF, 0xFFF5F2FF
    };

    private static final int[] BOARD_STRIPE_COLORS = {
            0xFFFFF066, 0xFFFFFFFF, 0xFFFFE066, 0xFF56F5FF,
            0xFF1B5A7A, 0xFFE83848, 0xFF6CF2FF, 0xFFFF4088
    };

    private static final int[] TRAIN_LOWER = { 0xFFFF7A26, 0xFF14A09C, 0xFF844EC6, 0xFF5FB02A };
    private static final int[] TRAIN_UPPER = { 0xFFFFF3DF, 0xFFEAFBF2, 0xFFF8ECFF, 0xFFFBF8DC };
    private static final int[] TRAIN_STRIPE = { 0xFFFFFFFF, 0xFFFFDE66, 0xFFFFAEC8, 0xFFFFD638 };
    private static final int[] TRAIN_ROOF = { 0xFFC25422, 0xFF0E6C72, 0xFF58348E, 0xFF3F7824 };

    // -------------------------------------------------------------------------
    // Procedural Mesh Container (VBO with pos[3] + normal[3])
    // -------------------------------------------------------------------------

    private static final class Mesh {
        final int vboId;
        final int vertexCount;

        Mesh(int vboId, int vertexCount) {
            this.vboId = vboId;
            this.vertexCount = vertexCount;
        }
    }

    private static final class MeshBuilder {
        private float[] data;
        private int count; // float count

        MeshBuilder(int initialVerts) {
            this.data = new float[Math.max(128, initialVerts * 6)];
            this.count = 0;
        }

        private void ensureCapacity(int extraFloats) {
            if (count + extraFloats > data.length) {
                int newLen = Math.max(data.length * 2, count + extraFloats);
                float[] next = new float[newLen];
                System.arraycopy(data, 0, next, 0, count);
                data = next;
            }
        }

        void vert(float x, float y, float z, float nx, float ny, float nz) {
            ensureCapacity(6);
            data[count++] = x;
            data[count++] = y;
            data[count++] = z;
            data[count++] = nx;
            data[count++] = ny;
            data[count++] = nz;
        }

        void tri(
                float ax, float ay, float az, float anx, float any, float anz,
                float bx, float by, float bz, float bnx, float bny, float bnz,
                float cx, float cy, float cz, float cnx, float cny, float cnz
        ) {
            vert(ax, ay, az, anx, any, anz);
            vert(bx, by, bz, bnx, bny, bnz);
            vert(cx, cy, cz, cnx, cny, cnz);
        }

        void flatQuad(
                float ax, float ay, float az,
                float bx, float by, float bz,
                float cx, float cy, float cz,
                float dx, float dy, float dz,
                float nx, float ny, float nz
        ) {
            tri(ax, ay, az, nx, ny, nz, bx, by, bz, nx, ny, nz, cx, cy, cz, nx, ny, nz);
            tri(ax, ay, az, nx, ny, nz, cx, cy, cz, nx, ny, nz, dx, dy, dz, nx, ny, nz);
        }

        Mesh upload() {
            int[] ids = new int[1];
            GLES30.glGenBuffers(1, ids, 0);
            int vbo = ids[0];
            FloatBuffer fb = ByteBuffer.allocateDirect(count * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer();
            fb.put(data, 0, count);
            fb.position(0);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 4, fb, GLES30.GL_STATIC_DRAW);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
            return new Mesh(vbo, count / 6);
        }
    }

    // -------------------------------------------------------------------------
    // Instance State (zero per-frame allocations)
    // -------------------------------------------------------------------------

    private final Object handleLock;
    private long nativeHandle;
    private final AudioSynth audioSynth;
    private final HudListener hudListener;

    private final ByteBuffer sceneHeaderBuf;
    private final ByteBuffer sceneItemsBuf;
    private final ByteBuffer audioBuf;
    private final ByteBuffer hudBuf;

    private final NativeBridge.SceneHeader hdr = new NativeBridge.SceneHeader();
    private final NativeBridge.HudSnapshot scratchHud = new NativeBridge.HudSnapshot();

    // Pre-allocated matrices
    private final float[] projMat = new float[16];
    private final float[] viewMat = new float[16];
    private final float[] vpMat = new float[16];
    private final float[] modelMat = new float[16];
    private final float[] rootMat = new float[16];
    private final float[] limbMat = new float[16];
    private final float[] normalMat = new float[9];

    // Shader programs & uniform locations
    private int skyProgram = 0;
    private int skyZenithLoc = -1;
    private int skyMidLoc = -1;
    private int skyHorizonLoc = -1;
    private int skyGroundLoc = -1;
    private int skySunColorLoc = -1;
    private int skySunPosLoc = -1;
    private int skyHorizonYLoc = -1;
    private int skyAspectLoc = -1;
    private int skyStarAlphaLoc = -1;
    private int skyTimeLoc = -1;

    private int worldProgram = 0;
    private int wModelLoc = -1;
    private int wNormalMatLoc = -1;
    private int wVpLoc = -1;
    private int wCamPosLoc = -1;
    private int wBendLoc = -1;
    private int wApplyBendLoc = -1;
    private int wColorLoc = -1;
    private int wSpecLoc = -1;
    private int wEmissiveLoc = -1;
    private int wSunDirLoc = -1;
    private int wSunColorLoc = -1;
    private int wSkyColorLoc = -1;
    private int wGroundColorLoc = -1;
    private int wFogColorLoc = -1;
    private int wFogRangeLoc = -1;

    private int flashProgram = 0;
    private int flashColorLoc = -1;

    // Procedural 3D meshes
    private Mesh meshBox;
    private Mesh meshCurvedBox;
    private Mesh meshSphere;
    private Mesh meshCapsule;
    private Mesh meshCoin;
    private Mesh meshRamp;
    private Mesh meshBoard;
    private Mesh meshDisc;
    private Mesh meshDiamond;

    private int boundVbo = -1;
    private float viewportW = 1080.0f;
    private float viewportH = 1920.0f;
    private long lastFrameNs = 0L;
    private long lastHudDispatchNs = 0L;
    private int lastScreen = -1;

    // Active frame camera & bend state
    private float curEyeX;
    private float curEyeY;
    private float curEyeZ;
    private float curBendX;
    private float curBendY;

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

        this.sceneHeaderBuf = ByteBuffer.allocateDirect(NativeBridge.SCENE_HEADER_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        this.sceneItemsBuf = ByteBuffer.allocateDirect(MAX_SCENE_ITEMS * NativeBridge.SCENE_ITEM_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        this.audioBuf = ByteBuffer.allocateDirect(MAX_AUDIO * NativeBridge.AUDIO_CUE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        this.hudBuf = ByteBuffer.allocateDirect(NativeBridge.HUD_STATE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    public void clearHandle() {
        synchronized (handleLock) {
            nativeHandle = 0L;
        }
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES30.glClearColor(0.08f, 0.58f, 0.88f, 1.0f);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LESS);
        GLES30.glEnable(GLES30.GL_CULL_FACE);
        GLES30.glCullFace(GLES30.GL_BACK);
        GLES30.glFrontFace(GLES30.GL_CW);
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);

        skyProgram = linkProgram(SKY_VERT_SRC, SKY_FRAG_SRC);
        skyZenithLoc = GLES30.glGetUniformLocation(skyProgram, "uZenith");
        skyMidLoc = GLES30.glGetUniformLocation(skyProgram, "uMidSky");
        skyHorizonLoc = GLES30.glGetUniformLocation(skyProgram, "uHorizon");
        skyGroundLoc = GLES30.glGetUniformLocation(skyProgram, "uGroundFill");
        skySunColorLoc = GLES30.glGetUniformLocation(skyProgram, "uSunColor");
        skySunPosLoc = GLES30.glGetUniformLocation(skyProgram, "uSunPos");
        skyHorizonYLoc = GLES30.glGetUniformLocation(skyProgram, "uHorizonY");
        skyAspectLoc = GLES30.glGetUniformLocation(skyProgram, "uAspect");
        skyStarAlphaLoc = GLES30.glGetUniformLocation(skyProgram, "uStarAlpha");
        skyTimeLoc = GLES30.glGetUniformLocation(skyProgram, "uTime");

        worldProgram = linkProgram(WORLD_VERT_SRC, WORLD_FRAG_SRC);
        wModelLoc = GLES30.glGetUniformLocation(worldProgram, "uModel");
        wNormalMatLoc = GLES30.glGetUniformLocation(worldProgram, "uNormalMat");
        wVpLoc = GLES30.glGetUniformLocation(worldProgram, "uVP");
        wCamPosLoc = GLES30.glGetUniformLocation(worldProgram, "uCamPos");
        wBendLoc = GLES30.glGetUniformLocation(worldProgram, "uBend");
        wApplyBendLoc = GLES30.glGetUniformLocation(worldProgram, "uApplyBend");
        wColorLoc = GLES30.glGetUniformLocation(worldProgram, "uColor");
        wSpecLoc = GLES30.glGetUniformLocation(worldProgram, "uSpecStrength");
        wEmissiveLoc = GLES30.glGetUniformLocation(worldProgram, "uEmissive");
        wSunDirLoc = GLES30.glGetUniformLocation(worldProgram, "uSunDir");
        wSunColorLoc = GLES30.glGetUniformLocation(worldProgram, "uSunColor");
        wSkyColorLoc = GLES30.glGetUniformLocation(worldProgram, "uSkyColor");
        wGroundColorLoc = GLES30.glGetUniformLocation(worldProgram, "uGroundColor");
        wFogColorLoc = GLES30.glGetUniformLocation(worldProgram, "uFogColor");
        wFogRangeLoc = GLES30.glGetUniformLocation(worldProgram, "uFogRange");

        flashProgram = linkProgram(FLASH_VERT_SRC, FLASH_FRAG_SRC);
        flashColorLoc = GLES30.glGetUniformLocation(flashProgram, "uFlashColor");

        meshBox = buildBoxMesh(1);
        meshCurvedBox = buildBoxMesh(16);
        meshSphere = buildSphereMesh(12, 18);
        meshCapsule = buildCapsuleMesh(12, 5);
        meshCoin = buildCoinMesh(20);
        meshRamp = buildRampMesh(10);
        meshBoard = buildHoverboardMesh(16);
        meshDisc = buildDiscMesh(16);
        meshDiamond = buildDiamondMesh();

        boundVbo = -1;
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

        boolean sceneOk;
        int itemCount;
        int copiedAudio;
        boolean hudOk;

        synchronized (handleLock) {
            if (nativeHandle == 0L) {
                GLES30.glDepthMask(true);
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
                return;
            }
            NativeBridge.nativeStep(nativeHandle, dt);
            sceneOk = NativeBridge.nativeSceneHeader(nativeHandle, sceneHeaderBuf) != 0;
            itemCount = sceneOk ? NativeBridge.nativeCopyScene(nativeHandle, sceneItemsBuf, MAX_SCENE_ITEMS) : 0;
            copiedAudio = NativeBridge.nativeCopyAudio(nativeHandle, audioBuf, MAX_AUDIO);
            hudOk = NativeBridge.nativeHud(nativeHandle, hudBuf) != 0;
        }

        GLES30.glDepthMask(true);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);

        if (sceneOk && worldProgram != 0) {
            hdr.readFrom(sceneHeaderBuf);
            renderScene3D(Math.min(itemCount, MAX_SCENE_ITEMS));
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

    // -------------------------------------------------------------------------
    // Main 3D Curved-World Render Pipeline
    // -------------------------------------------------------------------------

    private void renderScene3D(int itemCount) {
        int cityIdx = Math.max(0, Math.min(CITIES.length - 1, hdr.city));
        CityTheme theme = CITIES[cityIdx];
        boolean isHome = (hdr.screen == NativeBridge.SCREEN_HOME) || (hdr.screen >= NativeBridge.SCREEN_SHOP);
        boolean isLava = (hdr.mode == NativeBridge.MODE_FLOOR_IS_LAVA) || (cityIdx == 2);

        // Smooth Home-to-Run 3D camera swoop
        float chaseBlend;
        if (isHome) {
            chaseBlend = 0.0f;
        } else if (hdr.screen == NativeBridge.SCREEN_ENTER_RUN) {
            float t = clamp(1.0f - hdr.enterRunT / SWOOP_TIME, 0.0f, 1.0f);
            float inv = 1.0f - t;
            chaseBlend = 1.0f - inv * inv * inv;
        } else {
            chaseBlend = 1.0f;
        }

        float sway = (float) Math.sin(hdr.time * 0.45f);
        float heroX = -9.5f + 1.4f * sway;
        float heroY = 9.2f + 0.35f * (float) Math.sin(hdr.time * 0.65f);
        float heroZ = -24.0f;
        float heroYaw = (float) Math.atan2(-heroX * 0.88f, -heroZ);
        float heroPitch = 0.06f;

        float rush = clamp((hdr.speed - START_SPEED) / (MAX_SPEED - START_SPEED), 0.0f, 1.5f);
        float deadPull = (hdr.motorState == NativeBridge.MOTOR_DEAD) ? 7.0f : 0.0f;
        float chaseX = hdr.camX;
        float chaseY = hdr.camY - 4.2f;
        float chaseZ = hdr.camZ + 3.0f - deadPull;

        curEyeX = lerp(heroX, chaseX, chaseBlend);
        curEyeY = lerp(heroY, chaseY, chaseBlend);
        curEyeZ = lerp(heroZ, chaseZ, chaseBlend);

        float shakeAmp = hdr.shakeT * 1.35f;
        if (shakeAmp > 0.001f) {
            curEyeX += shakeAmp * (float) Math.sin(hdr.time * 83.0f);
            curEyeY += shakeAmp * 0.6f * (float) Math.cos(hdr.time * 67.0f);
        }

        float yaw = lerp(heroYaw, 0.0f, chaseBlend);
        float pitch = lerp(heroPitch, 0.28f, chaseBlend);
        float bank = clamp((hdr.runnerX * 0.75f - hdr.camX) * 0.0055f, -0.055f, 0.055f) * chaseBlend;

        curBendX = hdr.bendX * lerp(0.32f, 1.0f, chaseBlend);
        curBendY = hdr.bendY * lerp(0.45f, 1.0f, chaseBlend);

        float aspect = viewportW / Math.max(1.0f, viewportH);
        float fovY = lerp(52.0f, 62.0f + rush * 5.5f, chaseBlend);
        if (aspect < 0.75f) {
            // Slightly widen vertical FOV on tall portrait screens so all 3 lanes frame generously
            fovY += (0.75f - aspect) * 26.0f;
        }
        buildCameraVP(vpMat, curEyeX, curEyeY, curEyeZ, yaw, pitch, bank, fovY, aspect, 2.5f, 980.0f);

        // Pass 1: Sky Backdrop
        float horizonY = clamp(lerp(0.49f, 0.64f, chaseBlend) - curBendY * 45.0f, 0.35f, 0.78f);
        drawSky(theme, horizonY, aspect);

        // Pass 2: Opaque 3D Curved-World Geometry
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LESS);
        GLES30.glDepthMask(true);
        GLES30.glEnable(GLES30.GL_CULL_FACE);
        GLES30.glCullFace(GLES30.GL_BACK);
        GLES30.glFrontFace(GLES30.GL_CW);
        GLES30.glDisable(GLES30.GL_BLEND);

        GLES30.glUseProgram(worldProgram);
        boundVbo = -1;
        GLES30.glUniformMatrix4fv(wVpLoc, 1, false, vpMat, 0);
        GLES30.glUniform3f(wCamPosLoc, curEyeX, curEyeY, curEyeZ);
        GLES30.glUniform2f(wBendLoc, curBendX, curBendY);
        GLES30.glUniform1f(wApplyBendLoc, 1.0f);

        // Stylized warm sunlight from upper-left-front
        GLES30.glUniform3f(wSunDirLoc, -0.44f, 0.78f, -0.44f);
        setUniformRgb(wSunColorLoc, theme.sun);
        setUniformRgb(wSkyColorLoc, theme.midSky);
        setUniformRgb(wGroundColorLoc, theme.ground);
        setUniformRgb(wFogColorLoc, theme.horizon);
        GLES30.glUniform2f(wFogRangeLoc, theme.fogStart, theme.fogEnd);

        // Track, retaining walls, buildings, trees, signal gantries, clouds
        drawTrackAndWorld(theme, isLava, isHome);

        // Scene items — opaque pass (obstacles, coins, pickups)
        for (int i = 0; i < itemCount; i++) {
            int base = i * NativeBridge.SCENE_ITEM_BYTES;
            int cat = sceneItemsBuf.getInt(base);
            if (cat == NativeBridge.SCENE_CAT_OBSTACLE) {
                drawObstacleOpaque(base, theme);
            } else if (cat == NativeBridge.SCENE_CAT_COIN) {
                drawCoinOpaque(base);
            } else if (cat == NativeBridge.SCENE_CAT_PICKUP) {
                drawPickupOpaque(base);
            }
        }

        // Articulated 3D Runner & Hoverboard
        drawRunnerOpaque(isHome);

        // 3D Inspector Guard & Bulldog
        if (hdr.chaserVisible != 0 && !isHome) {
            drawChaserOpaque();
        }

        // Pass 3: Translucent Shadows, Headlight Glows, Auras, Flames & Particles
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        GLES30.glDepthMask(false);
        GLES30.glDisable(GLES30.GL_CULL_FACE);

        drawRunnerTranslucent(isHome);
        if (hdr.chaserVisible != 0 && !isHome) {
            drawChaserShadows();
        }

        for (int i = 0; i < itemCount; i++) {
            int base = i * NativeBridge.SCENE_ITEM_BYTES;
            int cat = sceneItemsBuf.getInt(base);
            if (cat == NativeBridge.SCENE_CAT_OBSTACLE) {
                drawObstacleTranslucent(base);
            } else if (cat == NativeBridge.SCENE_CAT_COIN) {
                drawCoinShadow(base);
            } else if (cat == NativeBridge.SCENE_CAT_PICKUP) {
                drawPickupAura(base);
            } else if (cat == NativeBridge.SCENE_CAT_PARTICLE) {
                drawParticle(base);
            }
        }

        // Pass 4: Impact/Revive Flash Overlay
        if (hdr.flashT > 0.005f && flashProgram != 0) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glUseProgram(flashProgram);
            float alpha = clamp(hdr.flashT * 1.4f, 0.0f, 0.65f);
            GLES30.glUniform4f(flashColorLoc, 1.0f, 0.96f, 0.88f, alpha);
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
        }

        // Restore clean default GL state
        GLES30.glDepthMask(true);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glEnable(GLES30.GL_CULL_FACE);
    }

    // -------------------------------------------------------------------------
    // Pass 1: Sky Backdrop
    // -------------------------------------------------------------------------

    private void drawSky(CityTheme theme, float horizonY, float aspect) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthMask(false);
        GLES30.glDisable(GLES30.GL_CULL_FACE);
        GLES30.glDisable(GLES30.GL_BLEND);

        GLES30.glUseProgram(skyProgram);
        setUniformRgb(skyZenithLoc, theme.zenith);
        setUniformRgb(skyMidLoc, theme.midSky);
        setUniformRgb(skyHorizonLoc, theme.horizon);
        setUniformRgb(skyGroundLoc, theme.ground);
        setUniformRgb(skySunColorLoc, theme.sun);
        GLES30.glUniform2f(skySunPosLoc, 0.22f, clamp(horizonY + 0.19f, 0.55f, 0.88f));
        GLES30.glUniform1f(skyHorizonYLoc, horizonY);
        GLES30.glUniform1f(skyAspectLoc, aspect);
        GLES30.glUniform1f(skyStarAlphaLoc, theme.starAlpha);
        GLES30.glUniform1f(skyTimeLoc, hdr.time);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
    }

    // -------------------------------------------------------------------------
    // Track, Retaining Walls, Buildings, Trees, Signal Gantries & 3D Clouds
    // -------------------------------------------------------------------------

    private void drawTrackAndWorld(CityTheme theme, boolean isLava, boolean isHome) {
        float startZ = curEyeZ - 30.0f;
        float trackLen = 900.0f;
        float midZ = startZ + trackLen * 0.5f;

        // 1. Track Ballast Bed (curved along Z)
        int ballastCol = theme.ballast;
        float ballastEmissive = 0.0f;
        if (isLava) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(hdr.time * 4.5f);
            ballastCol = lerpArgb(0xFFE03D10, 0xFFFF9A22, pulse);
            ballastEmissive = 0.55f;
        }
        drawMesh(meshCurvedBox, 0.0f, -1.2f, midZ, 64.0f, 2.4f, trackLen, 0.0f, 0.0f, 0.0f,
                ballastCol, 1.0f, 0.08f, ballastEmissive);

        // Outer sunlit ground embankments
        drawMesh(meshCurvedBox, -132.0f, -1.5f, midZ, 200.0f, 2.4f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.ground, 1.0f, 0.04f, 0.0f);
        drawMesh(meshCurvedBox, 132.0f, -1.5f, midZ, 200.0f, 2.4f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.ground, 1.0f, 0.04f, 0.0f);

        // 2. Lane dividers (subtle gravel ridges between lanes)
        int gravelRidge = darkenArgb(theme.ballast, 0.84f);
        drawMesh(meshCurvedBox, -10.0f, 0.08f, midZ, 2.6f, 0.25f, trackLen, 0.0f, 0.0f, 0.0f,
                gravelRidge, 1.0f, 0.05f, 0.0f);
        drawMesh(meshCurvedBox, 10.0f, 0.08f, midZ, 2.6f, 0.25f, trackLen, 0.0f, 0.0f, 0.0f,
                gravelRidge, 1.0f, 0.05f, 0.0f);

        // 3. Wooden railway sleepers (scrolling deterministically with world Z)
        float tieStep = 16.0f;
        float firstTie = (float) Math.floor((curEyeZ - 10.0f) / tieStep) * tieStep;
        for (float z = firstTie; z < curEyeZ + 520.0f; z += tieStep) {
            if (z < curEyeZ - 12.0f) continue;
            if (z - curEyeZ < 240.0f) {
                for (int lane = -1; lane <= 1; lane++) {
                    drawMesh(meshBox, lane * LANE_WIDTH, 0.14f, z, 15.2f, 0.28f, 2.3f, 0.0f, 0.0f, 0.0f,
                            theme.sleeper, 1.0f, 0.05f, 0.0f);
                }
            } else {
                drawMesh(meshBox, 0.0f, 0.14f, z, 56.0f, 0.28f, 2.4f, 0.0f, 0.0f, 0.0f,
                        theme.sleeper, 1.0f, 0.04f, 0.0f);
            }
        }

        // 4. Gleaming specular steel rails (2 per lane)
        for (int lane = -1; lane <= 1; lane++) {
            float lx = lane * LANE_WIDTH;
            drawMesh(meshCurvedBox, lx - 5.6f, 0.44f, midZ, 0.95f, 0.56f, trackLen, 0.0f, 0.0f, 0.0f,
                    theme.rail, 1.0f, 0.95f, 0.08f);
            drawMesh(meshCurvedBox, lx + 5.6f, 0.44f, midZ, 0.95f, 0.56f, trackLen, 0.0f, 0.0f, 0.0f,
                    theme.rail, 1.0f, 0.95f, 0.08f);
        }

        // 5. Left & Right Brick Retaining Walls with contrasting top trim caps
        drawMesh(meshCurvedBox, -35.0f, 6.0f, midZ, 6.0f, 12.0f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.wall, 1.0f, 0.08f, 0.0f);
        drawMesh(meshCurvedBox, 35.0f, 6.0f, midZ, 6.0f, 12.0f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.wall, 1.0f, 0.08f, 0.0f);
        drawMesh(meshCurvedBox, -35.0f, 12.6f, midZ, 7.2f, 1.3f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.wallTrim, 1.0f, 0.15f, 0.0f);
        drawMesh(meshCurvedBox, 35.0f, 12.6f, midZ, 7.2f, 1.3f, trackLen, 0.0f, 0.0f, 0.0f,
                theme.wallTrim, 1.0f, 0.15f, 0.0f);

        // 6. Trackside Buildings, Trees, & Overhead Signal Gantries
        float blockStep = 76.0f;
        int startCell = (int) Math.floor((curEyeZ - 60.0f) / blockStep);
        int endCell = (int) Math.floor((curEyeZ + 780.0f) / blockStep);

        for (int cell = startCell; cell <= endCell; cell++) {
            float cz = cell * blockStep;
            if (cz < curEyeZ - 55.0f) continue;

            // Left & right city buildings
            drawBuilding(theme, -1.0f, cz, cell * 2);
            drawBuilding(theme, 1.0f, cz + 22.0f, cell * 2 + 1);

            // Lush 3D trees tucked along retaining wall alcoves
            if (Math.floorMod(cell, 2) == 0) {
                drawTree(theme, -41.5f, cz + 38.0f, 1.05f + 0.18f * hash01(cell * 17 + 3));
            } else {
                drawTree(theme, 41.5f, cz - 14.0f, 0.95f + 0.22f * hash01(cell * 23 + 7));
            }

            // Overhead steel signal gantry spanning all 3 lanes
            if (Math.floorMod(cell, 3) == 1) {
                drawSignalGantry(theme, cz + 12.0f, cell);
            }
        }

        // 7. Parked Yard Trains in Home Screen backdrop for instant Subway Surfers yard atmosphere
        if (isHome) {
            drawTrainOpaque(-LANE_WIDTH, 18.0f, 16.0f, 28.0f, 95.0f, 0, false);
            drawTrainOpaque(LANE_WIDTH, 32.0f, 16.0f, 28.0f, 110.0f, 1, false);
            drawTrainOpaque(0.0f, 130.0f, 16.0f, 28.0f, 95.0f, 2, false);
        }

        // 8. Fluffy 3D Clouds high in the sunlit sky
        if (theme.cloudAlpha > 0.15f) {
            GLES30.glUniform1f(wApplyBendLoc, 0.0f);
            float cloudSpan = 160.0f;
            float baseCloudZ = curEyeZ + 220.0f;
            for (int i = 0; i < 6; i++) {
                float drift = (hdr.time * 3.5f + i * 37.0f) % 420.0f;
                float cx = -210.0f + drift;
                float cy = 148.0f + (i % 3) * 24.0f;
                float cz = baseCloudZ + i * (cloudSpan * 0.55f);
                float sc = 1.0f + (i % 3) * 0.28f;
                drawCloud3D(cx, cy, cz, sc);
            }
            GLES30.glUniform1f(wApplyBendLoc, 1.0f);
        }
    }

    private void drawBuilding(CityTheme theme, float side, float z, int seed) {
        float hRand = hash01(seed * 31 + 11);
        float wRand = hash01(seed * 19 + 5);
        float bw = 28.0f + wRand * 14.0f;
        float bh = 46.0f + hRand * 48.0f;
        float bl = 44.0f + hash01(seed * 13 + 9) * 16.0f;
        float bx = side * (41.0f + bw * 0.5f);
        int col = theme.buildings[Math.floorMod(seed, theme.buildings.length)];

        // Main building tower
        drawMesh(meshBox, bx, bh * 0.5f, z, bw, bh, bl, 0.0f, 0.0f, 0.0f, col, 1.0f, 0.08f, 0.0f);

        // Stepped roof / cornice
        drawMesh(meshBox, bx, bh + 2.2f, z, bw + 2.6f, 4.4f, bl + 2.6f, 0.0f, 0.0f, 0.0f,
                theme.roof, 1.0f, 0.12f, 0.0f);

        // Track-facing windows & storefront awning for close/mid buildings
        if (z - curEyeZ < 520.0f) {
            float faceX = bx - side * (bw * 0.5f + 0.35f);
            float winEmissive = (theme.starAlpha > 0.2f) ? 0.72f : 0.12f;
            int rows = (bh > 68.0f) ? 3 : 2;
            for (int r = 0; r < rows; r++) {
                float wy = 24.0f + r * 16.0f;
                if (wy > bh - 8.0f) break;
                drawMesh(meshBox, faceX, wy, z - bl * 0.22f, 0.9f, 7.0f, 8.5f, 0.0f, 0.0f, 0.0f,
                        theme.windowLit, 1.0f, 0.75f, winEmissive);
                drawMesh(meshBox, faceX, wy, z + bl * 0.22f, 0.9f, 7.0f, 8.5f, 0.0f, 0.0f, 0.0f,
                        theme.windowLit, 1.0f, 0.75f, winEmissive);
            }
            // Colorful awning overhang above retaining wall
            drawMesh(meshBox, faceX - side * 2.2f, 15.8f, z, 5.2f, 1.6f, bl * 0.72f,
                    0.0f, 0.0f, side * 0.22f, theme.roof, 1.0f, 0.12f, 0.0f);
        }
    }

    private void drawTree(CityTheme theme, float x, float z, float scale) {
        if (z - curEyeZ > 640.0f) return;
        float trunkH = 14.0f * scale;
        drawMesh(meshCapsule, x, 11.5f + trunkH * 0.45f, z, 3.0f * scale, trunkH, 3.0f * scale,
                0.0f, 0.0f, 0.0f, 0xFF6E432B, 1.0f, 0.05f, 0.0f);
        float topY = 11.5f + trunkH;
        drawMesh(meshSphere, x, topY + 2.0f * scale, z, 15.0f * scale, 13.5f * scale, 15.0f * scale,
                0.0f, 0.0f, 0.0f, theme.leaf, 1.0f, 0.08f, 0.0f);
        drawMesh(meshSphere, x - 3.6f * scale, topY + 5.5f * scale, z - 2.2f * scale,
                10.5f * scale, 9.8f * scale, 10.5f * scale,
                0.0f, 0.0f, 0.0f, theme.leafLit, 1.0f, 0.10f, 0.0f);
    }

    private void drawSignalGantry(CityTheme theme, float z, int seed) {
        if (z - curEyeZ > 720.0f) return;
        int steel = 0xFF435368;
        int steelLight = 0xFF6C7E96;
        // Left and right support towers
        drawMesh(meshBox, -33.0f, 24.0f, z, 3.2f, 48.0f, 3.2f, 0.0f, 0.0f, 0.0f, steel, 1.0f, 0.45f, 0.0f);
        drawMesh(meshBox, 33.0f, 24.0f, z, 3.2f, 48.0f, 3.2f, 0.0f, 0.0f, 0.0f, steel, 1.0f, 0.45f, 0.0f);
        // Overhead truss beam
        drawMesh(meshBox, 0.0f, 46.5f, z, 70.0f, 3.4f, 3.0f, 0.0f, 0.0f, 0.0f, steelLight, 1.0f, 0.50f, 0.0f);
        // 3 lane signal housings + glowing lamps
        for (int lane = -1; lane <= 1; lane++) {
            float lx = lane * LANE_WIDTH;
            drawMesh(meshBox, lx, 42.5f, z - 1.2f, 3.4f, 6.2f, 2.2f, 0.0f, 0.0f, 0.0f, 0xFF232C3A, 1.0f, 0.30f, 0.0f);
            int lightCol = (Math.floorMod(seed + lane, 3) == 0) ? 0xFF38FF72 : theme.lamp;
            drawMesh(meshSphere, lx, 43.2f, z - 2.3f, 2.1f, 2.1f, 1.2f, 0.0f, 0.0f, 0.0f, lightCol, 1.0f, 0.2f, 0.95f);
        }
    }

    private void drawCloud3D(float x, float y, float z, float s) {
        int white = 0xFFFFFFFF;
        int soft = 0xFFF2F7FF;
        drawMesh(meshSphere, x, y, z, 34.0f * s, 16.0f * s, 20.0f * s, 0.0f, 0.0f, 0.0f, white, 1.0f, 0.02f, 0.35f);
        drawMesh(meshSphere, x - 16.0f * s, y - 2.5f * s, z + 2.0f, 24.0f * s, 13.0f * s, 16.0f * s, 0.0f, 0.0f, 0.0f, soft, 1.0f, 0.02f, 0.30f);
        drawMesh(meshSphere, x + 17.0f * s, y - 2.0f * s, z + 1.0f, 25.0f * s, 13.5f * s, 17.0f * s, 0.0f, 0.0f, 0.0f, soft, 1.0f, 0.02f, 0.30f);
        drawMesh(meshSphere, x + 3.0f * s, y + 6.0f * s, z - 2.0f, 22.0f * s, 14.0f * s, 16.0f * s, 0.0f, 0.0f, 0.0f, white, 1.0f, 0.02f, 0.40f);
    }

    // -------------------------------------------------------------------------
    // Obstacles (Trains, Ramps, Barriers, Bushes, Pillars, Mystery Hurdles)
    // -------------------------------------------------------------------------

    private void drawObstacleOpaque(int base, CityTheme theme) {
        int kind = sceneItemsBuf.getInt(base + 4);
        int variant = sceneItemsBuf.getInt(base + 8);
        int flags = sceneItemsBuf.getInt(base + 12);
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float w = sceneItemsBuf.getFloat(base + 28);
        float h = sceneItemsBuf.getFloat(base + 32);
        float len = sceneItemsBuf.getFloat(base + 36);

        switch (kind) {
            case NativeBridge.OBS_STATIC_TRAIN:
            case NativeBridge.OBS_MOVING_TRAIN: {
                boolean moving = (kind == NativeBridge.OBS_MOVING_TRAIN) || ((flags & 4) != 0);
                drawTrainOpaque(x, z, w, h, len, variant, moving);
                break;
            }
            case NativeBridge.OBS_RAMP:
                drawRampOpaque(x, y, z, w, h, len);
                break;
            case NativeBridge.OBS_LOW_BARRIER:
                drawLowBarrierOpaque(x, y, z, w, h, len);
                break;
            case NativeBridge.OBS_HIGH_BARRIER:
                drawHighBarrierOpaque(x, y, z, w, h, len);
                break;
            case NativeBridge.OBS_FULL_BARRIER:
                drawFullBarrierOpaque(x, y, z, w, h, len);
                break;
            case NativeBridge.OBS_BUSH:
                drawBushOpaque(x, y, z, w, h, theme);
                break;
            case NativeBridge.OBS_PILLAR:
                drawPillarOpaque(x, y, z, w, h, len);
                break;
            case NativeBridge.OBS_TUNNEL_WALL:
                drawMesh(meshCurvedBox, x, y + h * 0.5f, z + len * 0.5f, w, h, len, 0.0f, 0.0f, 0.0f,
                        theme.wall, 1.0f, 0.12f, 0.0f);
                drawMesh(meshCurvedBox, x, y + h + 0.8f, z + len * 0.5f, w + 0.8f, 1.6f, len, 0.0f, 0.0f, 0.0f,
                        0xFFFFC826, 1.0f, 0.25f, 0.0f);
                break;
            case NativeBridge.OBS_MYSTERY_HURDLE:
                drawMysteryHurdleOpaque(x, y, z, w, h, len, (flags & 1) != 0);
                break;
            default:
                drawMesh(meshBox, x, y + h * 0.5f, z + len * 0.5f, w, h, len, 0.0f, 0.0f, 0.0f,
                        0xFFE05246, 1.0f, 0.2f, 0.0f);
                break;
        }
    }

    private void drawTrainOpaque(float x, float z, float w, float h, float len, int variant, boolean moving) {
        int idx = Math.floorMod(variant, 4);
        int lowerCol = moving ? 0xFFE6285A : TRAIN_LOWER[idx];
        int upperCol = moving ? 0xFFFFF3D4 : TRAIN_UPPER[idx];
        int stripeCol = moving ? 0xFFFFC820 : TRAIN_STRIPE[idx];
        int roofCol = moving ? 0xFF8C1C48 : TRAIN_ROOF[idx];

        float midZ = z + len * 0.5f;
        float dist = z - curEyeZ;

        // Undercarriage chassis & dark bogie frame
        drawMesh(meshCurvedBox, x, 1.8f, midZ, w * 0.88f, 3.2f, len * 0.98f, 0.0f, 0.0f, 0.0f,
                0xFF282D3C, 1.0f, 0.25f, 0.0f);

        // Lower painted body skirt (y: 3.2 -> 12.6)
        drawMesh(meshCurvedBox, x, 7.9f, midZ, w, 9.4f, len, 0.0f, 0.0f, 0.0f,
                lowerCol, 1.0f, 0.35f, 0.0f);

        // Racing accent stripe (y: 12.6 -> 14.5, slightly wider to avoid Z-fighting)
        drawMesh(meshCurvedBox, x, 13.55f, midZ, w + 0.24f, 1.9f, len + 0.15f, 0.0f, 0.0f, 0.0f,
                stripeCol, 1.0f, 0.45f, moving ? 0.18f : 0.0f);

        // Upper cabin body (y: 14.5 -> 25.4)
        drawMesh(meshCurvedBox, x, 19.95f, midZ, w * 0.98f, 10.9f, len * 0.995f, 0.0f, 0.0f, 0.0f,
                upperCol, 1.0f, 0.30f, 0.0f);

        // Walkable crowned roof deck (top aligns with ROOF_HEIGHT = h = 28.0)
        drawMesh(meshCurvedBox, x, h - 1.3f, midZ, w * 0.92f, 2.6f, len * 0.99f, 0.0f, 0.0f, 0.0f,
                roofCol, 1.0f, 0.22f, 0.0f);

        // Front nose windshield, bumper, and headlights (only if nose is ahead of camera)
        if (z > curEyeZ - 6.0f && dist < 760.0f) {
            // Glossy dark blue front windshield
            drawMesh(meshBox, x, 20.2f, z - 0.24f, w * 0.78f, 7.2f, 0.6f, 0.0f, 0.0f, 0.0f,
                    0xFF1F4E74, 1.0f, 0.95f, 0.08f);
            // Front bumper bar
            drawMesh(meshBox, x, 3.1f, z - 0.55f, w * 0.92f, 2.2f, 1.2f, 0.0f, 0.0f, 0.0f,
                    0xFF2B3142, 1.0f, 0.45f, 0.0f);

            // Twin headlights (blazing emissive yellow-white on moving trains!)
            int lampCol = moving ? 0xFFFFFFC8 : 0xFFC5D2DE;
            float lampEm = moving ? 1.0f : 0.05f;
            float lampSize = moving ? 3.2f : 2.2f;
            drawMesh(meshSphere, x - w * 0.30f, 8.2f, z - 0.35f, lampSize, lampSize, 1.2f,
                    0.0f, 0.0f, 0.0f, lampCol, 1.0f, 0.8f, lampEm);
            drawMesh(meshSphere, x + w * 0.30f, 8.2f, z - 0.35f, lampSize, lampSize, 1.2f,
                    0.0f, 0.0f, 0.0f, lampCol, 1.0f, 0.8f, lampEm);

            // Roof destination beacon on moving express trains
            if (moving) {
                drawMesh(meshBox, x, 25.4f, z - 0.3f, 6.4f, 1.8f, 0.8f, 0.0f, 0.0f, 0.0f,
                        0xFFFFE254, 1.0f, 0.4f, 0.95f);
            }
        }

        // Side cabin window strips & roof AC vents when reasonably close
        if (dist < 420.0f) {
            drawMesh(meshCurvedBox, x, 20.4f, midZ, w + 0.16f, 5.0f, len * 0.82f, 0.0f, 0.0f, 0.0f,
                    0xFF244F74, 1.0f, 0.90f, 0.06f);
            // Roof AC pods
            int pods = Math.max(1, Math.min(3, (int) (len / 48.0f)));
            for (int p = 0; p < pods; p++) {
                float pz = z + (p + 0.5f) * (len / pods);
                drawMesh(meshBox, x, h + 0.55f, pz, 7.6f, 1.1f, 9.0f, 0.0f, 0.0f, 0.0f,
                        darkenArgb(roofCol, 0.82f), 1.0f, 0.2f, 0.0f);
            }
        }
    }

    private void drawRampOpaque(float x, float y, float z, float w, float h, float len) {
        float midZ = z + len * 0.5f;
        // Sloped metal ramp deck
        drawMesh(meshRamp, x, y, midZ, w * 0.94f, h, len, 0.0f, 0.0f, 0.0f,
                0xFFD49228, 1.0f, 0.35f, 0.0f);
        // Yellow-black safety curb trims on left and right edges
        drawMesh(meshRamp, x - w * 0.46f, y + 0.25f, midZ, 1.2f, h, len, 0.0f, 0.0f, 0.0f,
                0xFFFFD62C, 1.0f, 0.30f, 0.12f);
        drawMesh(meshRamp, x + w * 0.46f, y + 0.25f, midZ, 1.2f, h, len, 0.0f, 0.0f, 0.0f,
                0xFFFFD62C, 1.0f, 0.30f, 0.12f);
    }

    private void drawLowBarrierOpaque(float x, float y, float z, float w, float h, float len) {
        float midZ = z + len * 0.5f;
        // Twin steel A-frame legs
        drawMesh(meshBox, x - w * 0.38f, y + h * 0.48f, midZ, 1.6f, h * 0.96f, 2.2f, 0.0f, 0.0f, 0.0f,
                0xFF3E485A, 1.0f, 0.35f, 0.0f);
        drawMesh(meshBox, x + w * 0.38f, y + h * 0.48f, midZ, 1.6f, h * 0.96f, 2.2f, 0.0f, 0.0f, 0.0f,
                0xFF3E485A, 1.0f, 0.35f, 0.0f);
        // Red-and-white striped barricade plank
        drawMesh(meshBox, x, y + h * 0.72f, midZ, w, h * 0.42f, 1.9f, 0.0f, 0.0f, 0.0f,
                0xFFFF3A3A, 1.0f, 0.25f, 0.05f);
        for (int s = -1; s <= 1; s++) {
            drawMesh(meshBox, x + s * (w * 0.28f), y + h * 0.72f, midZ, w * 0.13f, h * 0.44f, 2.08f,
                    0.0f, 0.0f, -0.25f, 0xFFFFF8EC, 1.0f, 0.25f, 0.05f);
        }
    }

    private void drawHighBarrierOpaque(float x, float y, float z, float w, float h, float len) {
        float midZ = z + len * 0.5f;
        float totalH = y + h;
        // Twin tall side posts reaching down to the ground so the roll-under opening is unmistakable
        drawMesh(meshBox, x - w * 0.46f, totalH * 0.5f, midZ, 1.8f, totalH, 2.4f, 0.0f, 0.0f, 0.0f,
                0xFF3C4658, 1.0f, 0.35f, 0.0f);
        drawMesh(meshBox, x + w * 0.46f, totalH * 0.5f, midZ, 1.8f, totalH, 2.4f, 0.0f, 0.0f, 0.0f,
                0xFF3C4658, 1.0f, 0.35f, 0.0f);
        // Elevated overhead signboard (y..y+h, open underneath!)
        drawMesh(meshBox, x, y + h * 0.55f, midZ, w, h * 0.76f, 2.2f, 0.0f, 0.0f, 0.0f,
                0xFFFF4040, 1.0f, 0.25f, 0.05f);
        // High-contrast white chevron stripes on upper board
        drawMesh(meshBox, x - w * 0.24f, y + h * 0.55f, midZ, w * 0.14f, h * 0.78f, 2.38f,
                0.0f, 0.0f, 0.22f, 0xFFFFFFFF, 1.0f, 0.25f, 0.05f);
        drawMesh(meshBox, x + w * 0.24f, y + h * 0.55f, midZ, w * 0.14f, h * 0.78f, 2.38f,
                0.0f, 0.0f, 0.22f, 0xFFFFFFFF, 1.0f, 0.25f, 0.05f);
        // Bottom warning bar
        drawMesh(meshBox, x, y + 0.9f, midZ, w, 1.6f, 2.5f, 0.0f, 0.0f, 0.0f,
                0xFFFFD02C, 1.0f, 0.35f, 0.10f);
    }

    private void drawFullBarrierOpaque(float x, float y, float z, float w, float h, float len) {
        float midZ = z + len * 0.5f;
        // Heavy full-height solid roadblock wall + hazard stripes
        drawMesh(meshBox, x - w * 0.46f, y + h * 0.5f, midZ, 2.0f, h, 2.8f, 0.0f, 0.0f, 0.0f,
                0xFF353E4F, 1.0f, 0.35f, 0.0f);
        drawMesh(meshBox, x + w * 0.46f, y + h * 0.5f, midZ, 2.0f, h, 2.8f, 0.0f, 0.0f, 0.0f,
                0xFF353E4F, 1.0f, 0.35f, 0.0f);
        drawMesh(meshBox, x, y + h * 0.5f, midZ, w * 0.92f, h * 0.90f, 2.4f, 0.0f, 0.0f, 0.0f,
                0xFFE63838, 1.0f, 0.22f, 0.04f);
        drawMesh(meshBox, x, y + h * 0.72f, midZ, w * 0.96f, 3.0f, 2.6f, 0.0f, 0.0f, 0.0f,
                0xFFFFD230, 1.0f, 0.30f, 0.08f);
        drawMesh(meshBox, x, y + h * 0.28f, midZ, w * 0.96f, 3.0f, 2.6f, 0.0f, 0.0f, 0.0f,
                0xFFFFFFFF, 1.0f, 0.30f, 0.06f);
    }

    private void drawBushOpaque(float x, float y, float z, float w, float h, CityTheme theme) {
        float midZ = z + 3.0f;
        drawMesh(meshSphere, x, y + h * 0.52f, midZ, w * 0.95f, h * 1.05f, 7.2f, 0.0f, 0.0f, 0.0f,
                theme.leaf, 1.0f, 0.08f, 0.0f);
        drawMesh(meshSphere, x - w * 0.28f, y + h * 0.42f, midZ - 0.8f, w * 0.56f, h * 0.78f, 5.8f,
                0.0f, 0.0f, 0.0f, theme.leafLit, 1.0f, 0.08f, 0.0f);
        drawMesh(meshSphere, x + w * 0.28f, y + h * 0.42f, midZ - 0.6f, w * 0.56f, h * 0.78f, 5.8f,
                0.0f, 0.0f, 0.0f, theme.leafLit, 1.0f, 0.08f, 0.0f);
    }

    private void drawPillarOpaque(float x, float y, float z, float w, float h, float len) {
        float midZ = z + len * 0.5f;
        drawMesh(meshBox, x, y + 1.5f, midZ, w + 2.2f, 3.0f, len + 2.2f, 0.0f, 0.0f, 0.0f,
                0xFF56657A, 1.0f, 0.25f, 0.0f);
        drawMesh(meshBox, x, y + h * 0.5f, midZ, w, h, len, 0.0f, 0.0f, 0.0f,
                0xFF8395AB, 1.0f, 0.30f, 0.0f);
        drawMesh(meshBox, x, y + 6.0f, midZ, w + 0.35f, 2.2f, len + 0.35f, 0.0f, 0.0f, 0.0f,
                0xFFFFCC28, 1.0f, 0.30f, 0.08f);
    }

    private void drawMysteryHurdleOpaque(float x, float y, float z, float w, float h, float len, boolean revealed) {
        float midZ = z + len * 0.5f;
        float bh = Math.max(h, 16.0f);
        int frameCol = revealed ? 0xFF38D4A8 : 0xFF7D3CE8;
        drawMesh(meshBox, x - w * 0.45f, bh * 0.5f, midZ, 2.0f, bh, 2.6f, 0.0f, 0.0f, 0.0f,
                frameCol, 1.0f, 0.45f, 0.25f);
        drawMesh(meshBox, x + w * 0.45f, bh * 0.5f, midZ, 2.0f, bh, 2.6f, 0.0f, 0.0f, 0.0f,
                frameCol, 1.0f, 0.45f, 0.25f);
        drawMesh(meshBox, x, bh - 1.2f, midZ, w, 2.4f, 2.8f, 0.0f, 0.0f, 0.0f,
                0xFFFFD840, 1.0f, 0.65f, 0.45f);
        // Spinning floating question gem in center
        float spin = hdr.time * 3.2f + z * 0.03f;
        drawMesh(meshDiamond, x, y + bh * 0.55f, midZ, 5.2f, 6.2f, 5.2f, 0.0f, spin, 0.0f,
                0xFFFFE046, 1.0f, 0.90f, 0.65f);
    }

    private void drawObstacleTranslucent(int base) {
        int kind = sceneItemsBuf.getInt(base + 4);
        int flags = sceneItemsBuf.getInt(base + 12);
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float w = sceneItemsBuf.getFloat(base + 28);
        float h = sceneItemsBuf.getFloat(base + 32);

        boolean moving = (kind == NativeBridge.OBS_MOVING_TRAIN) || ((flags & 4) != 0);
        if (moving && z > curEyeZ + 2.0f && z < curEyeZ + 620.0f) {
            // Twin warm glowing headlight bloom halos & forward light beams
            float pulse = 0.88f + 0.12f * (float) Math.sin(hdr.time * 18.0f);
            drawMesh(meshSphere, x - w * 0.30f, 8.2f, z - 1.8f, 7.5f * pulse, 7.5f * pulse, 4.0f,
                    0.0f, 0.0f, 0.0f, 0xFFFFEE88, 0.38f, 0.0f, 1.0f);
            drawMesh(meshSphere, x + w * 0.30f, 8.2f, z - 1.8f, 7.5f * pulse, 7.5f * pulse, 4.0f,
                    0.0f, 0.0f, 0.0f, 0xFFFFEE88, 0.38f, 0.0f, 1.0f);
            // Ground light splash ahead of the oncoming express train
            drawMesh(meshDisc, x, 0.35f, z - 12.0f, w * 1.15f, 1.0f, 22.0f,
                    0.0f, 0.0f, 0.0f, 0xFFFFF2A0, 0.26f, 0.0f, 1.0f);
        } else if (kind == NativeBridge.OBS_MYSTERY_HURDLE) {
            float bh = Math.max(h, 16.0f);
            drawMesh(meshBox, x, y + bh * 0.5f, z + 1.5f, w * 0.86f, bh * 0.85f, 0.9f,
                    0.0f, 0.0f, 0.0f, 0xFFB068FF, 0.34f, 0.2f, 0.85f);
        }
    }

    // -------------------------------------------------------------------------
    // Coins & Power-Ups
    // -------------------------------------------------------------------------

    private void drawCoinOpaque(int base) {
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float spin = hdr.time * 4.0f + z * 0.045f;
        float bob = (float) Math.sin(hdr.time * 5.0f + z * 0.06f) * 0.65f;
        drawMesh(meshCoin, x, y + bob, z, 5.4f, 5.4f, 5.4f, 0.0f, spin, 0.0f,
                0xFFFFCE26, 1.0f, 1.25f, 0.22f);
    }

    private void drawCoinShadow(int base) {
        int flags = sceneItemsBuf.getInt(base + 12);
        if ((flags & 2) != 0) return; // Sky coin — no ground shadow
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        if (z - curEyeZ > 320.0f) return;
        float floorY = (y > 26.0f) ? 28.18f : 0.22f;
        float hAbove = Math.max(0.0f, y - floorY);
        if (hAbove > 18.0f) return;
        float s = clamp(1.0f - hAbove / 22.0f, 0.35f, 1.0f) * 4.2f;
        drawMesh(meshDisc, x, floorY, z, s, 1.0f, s, 0.0f, 0.0f, 0.0f,
                0xFF1A1430, 0.28f * (s / 4.2f), 0.0f, 0.0f);
    }

    private void drawPickupOpaque(int base) {
        int kind = sceneItemsBuf.getInt(base + 4);
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float spin = hdr.time * 2.8f + z * 0.02f;
        float bob = (float) Math.sin(hdr.time * 4.2f + z * 0.04f) * 1.2f;
        float py = y + 1.5f + bob;

        switch (kind) {
            case NativeBridge.PICKUP_KEY:
                // Gleaming cyan key bow + shaft + teeth
                drawMesh(meshSphere, x, py + 2.4f, z, 4.4f, 4.4f, 1.6f, 0.0f, spin, 0.0f,
                        0xFF42EAFF, 1.0f, 1.1f, 0.45f);
                drawMesh(meshBox, x, py - 1.2f, z, 1.6f, 5.2f, 1.4f, 0.0f, spin, 0.0f,
                        0xFF42EAFF, 1.0f, 1.1f, 0.45f);
                drawMesh(meshBox, x + 1.4f * (float) Math.cos(spin), py - 2.6f, z - 1.4f * (float) Math.sin(spin),
                        2.4f, 1.6f, 1.4f, 0.0f, spin, 0.0f, 0xFFB8F8FF, 1.0f, 1.0f, 0.55f);
                break;

            case NativeBridge.PICKUP_MAGNET:
                // Classic red U-shaped horseshoe magnet with silver tips
                setTransform(rootMat, x, py, z, 0.0f, spin, 0.25f);
                drawChild(rootMat, meshBox, -2.4f, 0.6f, 0.0f, 1.9f, 5.6f, 2.0f, 0.0f, 0.0f, 0.0f, 0xFFFF364A, 1.0f, 0.7f, 0.25f);
                drawChild(rootMat, meshBox, 2.4f, 0.6f, 0.0f, 1.9f, 5.6f, 2.0f, 0.0f, 0.0f, 0.0f, 0xFFFF364A, 1.0f, 0.7f, 0.25f);
                drawChild(rootMat, meshBox, 0.0f, -2.4f, 0.0f, 6.7f, 2.0f, 2.0f, 0.0f, 0.0f, 0.0f, 0xFFFF364A, 1.0f, 0.7f, 0.25f);
                drawChild(rootMat, meshBox, -2.4f, 3.6f, 0.0f, 2.0f, 1.6f, 2.1f, 0.0f, 0.0f, 0.0f, 0xFFE6F4FF, 1.0f, 1.0f, 0.35f);
                drawChild(rootMat, meshBox, 2.4f, 3.6f, 0.0f, 2.0f, 1.6f, 2.1f, 0.0f, 0.0f, 0.0f, 0xFFE6F4FF, 1.0f, 1.0f, 0.35f);
                break;

            case NativeBridge.PICKUP_DOUBLE_SCORE:
                // Spinning gold 2x star gem
                drawMesh(meshDiamond, x, py, z, 7.0f, 7.6f, 3.4f, 0.0f, spin, 0.0f,
                        0xFFFFD428, 1.0f, 1.2f, 0.55f);
                drawMesh(meshBox, x, py, z, 5.8f, 2.0f, 2.4f, 0.0f, spin, 0.65f,
                        0xFFFFFA9C, 1.0f, 1.0f, 0.75f);
                break;

            case NativeBridge.PICKUP_SNEAKERS:
                // Super Sneakers twin green-and-white spring shoes
                setTransform(rootMat, x, py, z, 0.0f, spin, 0.15f);
                drawChild(rootMat, meshBox, -2.0f, 0.4f, 0.0f, 2.8f, 3.2f, 5.6f, 0.0f, 0.0f, 0.0f, 0xFF34E87A, 1.0f, 0.5f, 0.25f);
                drawChild(rootMat, meshBox, -2.0f, -1.6f, 0.0f, 3.0f, 1.2f, 6.0f, 0.0f, 0.0f, 0.0f, 0xFFFFFFFF, 1.0f, 0.4f, 0.25f);
                drawChild(rootMat, meshBox, 2.0f, 0.8f, 0.4f, 2.8f, 3.2f, 5.6f, 0.0f, 0.0f, 0.0f, 0xFF34E87A, 1.0f, 0.5f, 0.25f);
                drawChild(rootMat, meshBox, 2.0f, -1.2f, 0.4f, 3.0f, 1.2f, 6.0f, 0.0f, 0.0f, 0.0f, 0xFFFFFFFF, 1.0f, 0.4f, 0.25f);
                break;

            case NativeBridge.PICKUP_JETPACK:
                // Twin-tank orange-and-chrome paint jetpack
                setTransform(rootMat, x, py, z, 0.15f, spin, 0.0f);
                drawChild(rootMat, meshCapsule, -2.0f, 0.0f, 0.0f, 2.9f, 6.8f, 2.9f, 0.0f, 0.0f, 0.0f, 0xFFFF6E24, 1.0f, 0.85f, 0.30f);
                drawChild(rootMat, meshCapsule, 2.0f, 0.0f, 0.0f, 2.9f, 6.8f, 2.9f, 0.0f, 0.0f, 0.0f, 0xFFFF6E24, 1.0f, 0.85f, 0.30f);
                drawChild(rootMat, meshBox, 0.0f, 0.4f, 0.0f, 4.4f, 2.6f, 1.8f, 0.0f, 0.0f, 0.0f, 0xFF56E4FF, 1.0f, 0.9f, 0.45f);
                break;

            case NativeBridge.PICKUP_POGO:
                // Magenta-gold spring pogo stick
                setTransform(rootMat, x, py, z, 0.0f, spin, 0.28f);
                drawChild(rootMat, meshCapsule, 0.0f, 0.0f, 0.0f, 1.5f, 8.6f, 1.5f, 0.0f, 0.0f, 0.0f, 0xFFEA5CFF, 1.0f, 0.7f, 0.35f);
                drawChild(rootMat, meshBox, 0.0f, 3.6f, 0.0f, 5.4f, 1.2f, 1.2f, 0.0f, 0.0f, 0.0f, 0xFFFFD238, 1.0f, 0.8f, 0.35f);
                drawChild(rootMat, meshBox, 0.0f, -2.2f, 0.0f, 4.2f, 1.0f, 1.4f, 0.0f, 0.0f, 0.0f, 0xFF42E6FF, 1.0f, 0.8f, 0.35f);
                break;

            case NativeBridge.PICKUP_SHIELD:
                drawMesh(meshDiamond, x, py, z, 6.4f, 7.6f, 2.8f, 0.0f, spin, 0.0f,
                        0xFF38D8FF, 1.0f, 1.0f, 0.65f);
                break;

            case NativeBridge.PICKUP_MYSTERY_BOX:
                setTransform(rootMat, x, py, z, 0.12f, spin, 0.0f);
                drawChild(rootMat, meshBox, 0.0f, 0.0f, 0.0f, 6.2f, 5.8f, 6.2f, 0.0f, 0.0f, 0.0f, 0xFF9C46F2, 1.0f, 0.45f, 0.22f);
                drawChild(rootMat, meshBox, 0.0f, 0.0f, 0.0f, 6.5f, 6.0f, 1.6f, 0.0f, 0.0f, 0.0f, 0xFFFFD434, 1.0f, 0.9f, 0.35f);
                drawChild(rootMat, meshBox, 0.0f, 0.0f, 0.0f, 1.6f, 6.0f, 6.5f, 0.0f, 0.0f, 0.0f, 0xFFFFD434, 1.0f, 0.9f, 0.35f);
                break;

            case NativeBridge.PICKUP_DAILY_LETTER:
                drawMesh(meshBox, x, py, z, 6.2f, 6.2f, 1.8f, 0.0f, spin, 0.0f,
                        0xFFFFD636, 1.0f, 0.95f, 0.45f);
                drawMesh(meshBox, x, py, z, 4.4f, 4.4f, 2.1f, 0.0f, spin, 0.0f,
                        0xFF28B8FF, 1.0f, 0.8f, 0.55f);
                break;

            case NativeBridge.PICKUP_TIME_BONUS:
                drawMesh(meshCoin, x, py, z, 6.8f, 6.8f, 6.8f, 0.0f, spin, 0.0f,
                        0xFF42F0FF, 1.0f, 1.1f, 0.55f);
                break;

            default:
                drawMesh(meshDiamond, x, py, z, 6.5f, 7.5f, 6.5f, 0.0f, spin, 0.0f,
                        0xFFD85CFF, 1.0f, 1.0f, 0.55f);
                break;
        }
    }

    private void drawPickupAura(int base) {
        int kind = sceneItemsBuf.getInt(base + 4);
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float bob = (float) Math.sin(hdr.time * 4.2f + z * 0.04f) * 1.2f;
        float pulse = 1.0f + 0.14f * (float) Math.sin(hdr.time * 6.5f + z * 0.05f);

        int auraCol;
        if (kind == NativeBridge.PICKUP_KEY || kind == NativeBridge.PICKUP_SHIELD || kind == NativeBridge.PICKUP_TIME_BONUS) {
            auraCol = 0xFF46F0FF;
        } else if (kind == NativeBridge.PICKUP_SNEAKERS) {
            auraCol = 0xFF46FF88;
        } else if (kind == NativeBridge.PICKUP_JETPACK) {
            auraCol = 0xFFFF9036;
        } else if (kind == NativeBridge.PICKUP_MAGNET) {
            auraCol = 0xFFFF4658;
        } else {
            auraCol = 0xFFFFDE4A;
        }
        drawMesh(meshSphere, x, y + 1.5f + bob, z, 11.0f * pulse, 11.0f * pulse, 11.0f * pulse,
                0.0f, 0.0f, 0.0f, auraCol, 0.24f, 0.0f, 1.0f);
    }

    private void drawParticle(int base) {
        float x = sceneItemsBuf.getFloat(base + 16);
        float y = sceneItemsBuf.getFloat(base + 20);
        float z = sceneItemsBuf.getFloat(base + 24);
        float size = sceneItemsBuf.getFloat(base + 28);
        float lifeRatio = clamp(sceneItemsBuf.getFloat(base + 40), 0.0f, 1.0f);
        int argb = sceneItemsBuf.getInt(base + 44);
        float s = Math.max(0.6f, size * (0.45f + 0.85f * lifeRatio));
        drawMesh(meshSphere, x, y, z, s, s, s, 0.0f, 0.0f, 0.0f,
                argb, lifeRatio * 0.85f, 0.2f, 0.90f);
    }

    // -------------------------------------------------------------------------
    // Articulated 3D Human Runner (Hoodie, Backwards Cap, Backpack, Board, Jetpack)
    // -------------------------------------------------------------------------

    private void drawRunnerOpaque(boolean isHome) {
        RunnerStyle st = RUNNERS[Math.floorMod(hdr.selectedChar, RUNNERS.length)];
        int boardIdx = Math.floorMod(hdr.selectedBoard, BOARD_MAIN_COLORS.length);
        boolean onBoard = hdr.boardT > 0.0f && !isHome;
        boolean flying = hdr.jetpackT > 0.0f && !isHome;
        boolean onPogo = hdr.pogoT > 0.0f && !isHome;
        boolean superShoes = hdr.sneakersT > 0.0f && !isHome;
        boolean rolling = (hdr.motorState == NativeBridge.MOTOR_ROLLING || hdr.rollProgress > 0.001f) && !isHome;
        boolean airborne = (hdr.motorState == NativeBridge.MOTOR_JUMPING
                || hdr.motorState == NativeBridge.MOTOR_FALLING
                || hdr.motorState == NativeBridge.MOTOR_DIVING) && !isHome;
        boolean dead = (hdr.motorState == NativeBridge.MOTOR_DEAD) && !isHome;

        float rx = isHome ? 0.0f : hdr.runnerX;
        float ry = isHome ? 0.0f : hdr.runnerY;
        float rz = isHome ? 0.0f : hdr.runnerZ;

        // Hoverboard deck right beneath feet
        if (onBoard) {
            float hoverBob = 0.85f + 0.22f * (float) Math.sin(hdr.time * 9.0f);
            float boardRoll = -hdr.laneLean * 0.34f;
            float boardPitch = airborne ? clamp(hdr.runnerVy * 0.0035f, -0.35f, 0.35f) : 0.0f;
            setTransform(rootMat, rx, ry + hoverBob, rz, boardPitch, -hdr.laneLean * 0.14f, boardRoll);
            drawChild(rootMat, meshBoard, 0.0f, 0.0f, 0.0f, 4.4f, 0.85f, 9.6f, 0.0f, 0.0f, 0.0f,
                    BOARD_MAIN_COLORS[boardIdx], 1.0f, 0.75f, 0.15f);
            drawChild(rootMat, meshBox, 0.0f, 0.38f, 0.0f, 1.4f, 0.25f, 7.0f, 0.0f, 0.0f, 0.0f,
                    BOARD_STRIPE_COLORS[boardIdx], 1.0f, 0.85f, 0.35f);
            ry += 1.35f;
        }

        // Pogo stick below runner
        if (onPogo) {
            setTransform(rootMat, rx, ry + 3.2f, rz, 0.1f, 0.0f, -hdr.laneLean * 0.2f);
            drawChild(rootMat, meshCapsule, 0.0f, 0.0f, 0.0f, 1.0f, 7.8f, 1.0f, 0.0f, 0.0f, 0.0f,
                    0xFFEA5CFF, 1.0f, 0.7f, 0.25f);
            drawChild(rootMat, meshBox, 0.0f, 3.0f, 0.0f, 4.2f, 0.9f, 0.9f, 0.0f, 0.0f, 0.0f,
                    0xFFFFD238, 1.0f, 0.8f, 0.25f);
            ry += 2.0f;
        }

        // Compute root pose: yaw, pitch (360° somersault when rolling!), roll/bank, vertical bob
        float phase = hdr.animPhase;
        float stride = (float) Math.sin(phase);
        float bob = 0.0f;
        float bodyYaw = 0.0f;
        float bodyPitch = 0.14f;
        float bodyRoll = -hdr.laneLean * 0.28f;
        float pivotY = 5.4f;

        if (isHome) {
            // Hero pose: turned toward the left-front hero camera with lively idle bounce
            bodyYaw = PI - 0.32f + 0.08f * (float) Math.sin(hdr.time * 1.1f);
            bodyPitch = 0.03f;
            bodyRoll = 0.03f * (float) Math.sin(hdr.time * 1.6f);
            bob = 0.28f * (float) Math.abs(Math.sin(hdr.time * 2.4f));
        } else if (dead) {
            bodyPitch = -1.25f;
            bodyRoll = 0.45f;
            pivotY = 2.6f;
        } else if (flying) {
            // Horizontal superhero jetpack flight
            bodyPitch = 1.08f;
            bodyRoll = -hdr.laneLean * 0.42f;
            bob = 0.55f * (float) Math.sin(hdr.time * 7.5f);
        } else if (rolling) {
            // Full 360-degree forward somersault!
            bodyPitch = hdr.rollProgress * TWO_PI;
            pivotY = 3.2f;
        } else if (onBoard) {
            // Cool sideways skateboard/hoverboard crouch stance
            bodyYaw = 0.72f;
            bodyPitch = 0.20f;
            bodyRoll = -hdr.laneLean * 0.36f;
            pivotY = 4.9f;
            bob = 0.22f * (float) Math.sin(hdr.time * 9.0f);
        } else if (airborne) {
            bodyPitch = clamp(0.18f - hdr.runnerVy * 0.003f, -0.25f, 0.48f);
        } else {
            // Dynamic sprint bob & stumble wobble
            bob = 0.45f * (float) Math.abs(Math.cos(phase));
            if (hdr.stumbleT > 0.0f) {
                bodyRoll += 0.22f * (float) Math.sin(hdr.time * 24.0f);
            }
        }

        setTransform(rootMat, rx, ry + pivotY + bob, rz, bodyPitch, bodyYaw, bodyRoll);

        // Articulated joint angles (radians)
        float leftHip;
        float rightHip;
        float leftKnee;
        float rightKnee;
        float leftArm;
        float rightArm;

        if (isHome) {
            leftHip = -0.10f;
            rightHip = 0.12f;
            leftKnee = 0.14f;
            rightKnee = 0.18f;
            leftArm = 0.18f + 0.10f * (float) Math.sin(hdr.time * 2.2f);
            rightArm = -0.22f - 0.08f * (float) Math.sin(hdr.time * 2.2f);
        } else if (flying) {
            leftHip = -0.22f + 0.12f * (float) Math.sin(hdr.time * 8.0f);
            rightHip = -0.18f - 0.12f * (float) Math.sin(hdr.time * 8.0f);
            leftKnee = 0.25f;
            rightKnee = 0.25f;
            leftArm = 0.65f;
            rightArm = 0.65f;
        } else if (rolling) {
            leftHip = 1.35f;
            rightHip = 1.35f;
            leftKnee = 1.45f;
            rightKnee = 1.45f;
            leftArm = 1.2f;
            rightArm = 1.2f;
        } else if (onBoard) {
            leftHip = 0.35f;
            rightHip = -0.35f;
            leftKnee = 0.45f;
            rightKnee = 0.45f;
            leftArm = 0.45f;
            rightArm = -0.45f;
        } else if (airborne) {
            leftHip = 0.85f;
            rightHip = -0.45f;
            leftKnee = 0.95f;
            rightKnee = 0.55f;
            leftArm = 1.05f;
            rightArm = -0.65f;
        } else {
            leftHip = stride * 0.92f;
            rightHip = -stride * 0.92f;
            leftKnee = Math.max(0.12f, -stride * 0.88f + 0.32f);
            rightKnee = Math.max(0.12f, stride * 0.88f + 0.32f);
            leftArm = -stride * 0.85f;
            rightArm = stride * 0.85f;
        }

        // --- Torso (Hoodie + Contrast Stripe + Waist) ---
        drawChild(rootMat, meshCapsule, 0.0f, 1.3f, 0.0f, 3.2f, 4.4f, 2.2f, 0.0f, 0.0f, 0.0f,
                st.hoodie, 1.0f, 0.18f, 0.0f);
        drawChild(rootMat, meshBox, 0.0f, 1.4f, 0.0f, 3.35f, 0.85f, 2.3f, 0.0f, 0.0f, 0.0f,
                st.accent, 1.0f, 0.25f, 0.0f);
        // Hoodie collar
        drawChild(rootMat, meshSphere, 0.0f, 3.35f, -0.15f, 2.4f, 1.2f, 2.2f, 0.0f, 0.0f, 0.0f,
                st.accent, 1.0f, 0.20f, 0.0f);
        // Pelvis / Shorts hip block
        drawChild(rootMat, meshSphere, 0.0f, -0.65f, 0.0f, 2.8f, 1.8f, 2.1f, 0.0f, 0.0f, 0.0f,
                st.pants, 1.0f, 0.12f, 0.0f);

        // --- Head, Hair, Eyes, & Backwards Baseball Cap ---
        drawChild(rootMat, meshSphere, 0.0f, 4.85f, 0.05f, 2.75f, 2.85f, 2.75f, 0.0f, 0.0f, 0.0f,
                st.skin, 1.0f, 0.18f, 0.0f);
        // Stylized hair tuft at front forehead
        drawChild(rootMat, meshSphere, 0.0f, 5.2f, 0.95f, 2.2f, 1.1f, 1.2f, 0.0f, 0.0f, 0.0f,
                st.hair, 1.0f, 0.14f, 0.0f);
        // Eyes (especially charming on Home hero shot!)
        drawChild(rootMat, meshSphere, -0.52f, 4.95f, 1.25f, 0.42f, 0.48f, 0.30f, 0.0f, 0.0f, 0.0f,
                0xFF1A1E2E, 1.0f, 0.9f, 0.0f);
        drawChild(rootMat, meshSphere, 0.52f, 4.95f, 1.25f, 0.42f, 0.48f, 0.30f, 0.0f, 0.0f, 0.0f,
                0xFF1A1E2E, 1.0f, 0.9f, 0.0f);
        // Backwards Baseball Cap dome + backwards brim sticking out along -Z!
        drawChild(rootMat, meshSphere, 0.0f, 5.55f, -0.10f, 2.95f, 1.95f, 3.05f, -0.15f, 0.0f, 0.0f,
                st.cap, 1.0f, 0.24f, 0.0f);
        drawChild(rootMat, meshBox, 0.0f, 5.15f, -1.85f, 2.35f, 0.38f, 1.85f, 0.18f, 0.0f, 0.0f,
                st.cap, 1.0f, 0.24f, 0.0f);
        drawChild(rootMat, meshBox, 0.0f, 5.65f, 1.28f, 1.0f, 0.65f, 0.35f, 0.0f, 0.0f, 0.0f,
                st.accent, 1.0f, 0.30f, 0.0f);

        // --- Backpack OR Twin-Tank Paint Jetpack ---
        if (flying) {
            drawChild(rootMat, meshCapsule, -0.95f, 1.5f, -1.65f, 1.55f, 3.8f, 1.55f, 0.0f, 0.0f, 0.0f,
                    0xFFFF6622, 1.0f, 0.85f, 0.25f);
            drawChild(rootMat, meshCapsule, 0.95f, 1.5f, -1.65f, 1.55f, 3.8f, 1.55f, 0.0f, 0.0f, 0.0f,
                    0xFFFF6622, 1.0f, 0.85f, 0.25f);
            drawChild(rootMat, meshBox, 0.0f, 1.8f, -1.45f, 2.6f, 1.4f, 0.9f, 0.0f, 0.0f, 0.0f,
                    0xFF42E6FF, 1.0f, 0.9f, 0.45f);
        } else {
            drawChild(rootMat, meshBox, 0.0f, 1.45f, -1.45f, 2.35f, 2.95f, 1.35f, 0.0f, 0.0f, 0.0f,
                    st.backpack, 1.0f, 0.22f, 0.0f);
            drawChild(rootMat, meshBox, 0.0f, 0.9f, -2.05f, 1.75f, 1.35f, 0.55f, 0.0f, 0.0f, 0.0f,
                    st.accent, 1.0f, 0.25f, 0.0f);
        }

        // --- Articulated Arms (Upper + Forearm + Hand) ---
        drawArticulatedArm(-1.95f, leftArm, onBoard ? -0.35f : -0.14f, st.hoodie, st.skin);
        drawArticulatedArm(1.95f, rightArm, onBoard ? 0.35f : 0.14f, st.hoodie, st.skin);

        // --- Articulated Legs (Thigh + Calf + Chunky 3D Sneaker / Super Sneakers) ---
        drawArticulatedLeg(-0.88f, leftHip, leftKnee, st.pants, superShoes ? 0xFF34E87A : st.shoes, superShoes);
        drawArticulatedLeg(0.88f, rightHip, rightKnee, st.pants, superShoes ? 0xFF34E87A : st.shoes, superShoes);
    }

    private void drawArticulatedArm(float shoulderX, float swingAngle, float spreadZ, int sleeveCol, int skinCol) {
        // Upper arm from shoulder
        composeChild(rootMat, limbMat, shoulderX, 2.75f, 0.0f, swingAngle, 0.0f, spreadZ);
        drawChild(limbMat, meshCapsule, 0.0f, -1.05f, 0.0f, 1.05f, 2.3f, 1.05f, 0.0f, 0.0f, 0.0f,
                sleeveCol, 1.0f, 0.18f, 0.0f);
        // Forearm + hand bent slightly forward
        drawChild(limbMat, meshCapsule, 0.0f, -2.55f, 0.45f, 0.90f, 2.0f, 0.90f, -0.45f, 0.0f, 0.0f,
                skinCol, 1.0f, 0.18f, 0.0f);
        drawChild(limbMat, meshSphere, 0.0f, -3.45f, 0.88f, 0.95f, 0.95f, 0.95f, 0.0f, 0.0f, 0.0f,
                skinCol, 1.0f, 0.18f, 0.0f);
    }

    private void drawArticulatedLeg(
            float hipX, float hipAngle, float kneeBend, int pantsCol, int shoeCol, boolean superShoes
    ) {
        composeChild(rootMat, limbMat, hipX, -0.95f, 0.0f, hipAngle, 0.0f, 0.0f);
        // Thigh
        drawChild(limbMat, meshCapsule, 0.0f, -1.2f, 0.0f, 1.25f, 2.6f, 1.25f, 0.0f, 0.0f, 0.0f,
                pantsCol, 1.0f, 0.14f, 0.0f);
        // Calf angled backward at knee
        float kneeY = -2.35f;
        float calfX = 0.0f;
        float calfY = kneeY - (float) Math.cos(kneeBend) * 1.15f;
        float calfZ = -(float) Math.sin(kneeBend) * 1.15f;
        drawChild(limbMat, meshCapsule, calfX, calfY, calfZ, 1.05f, 2.4f, 1.05f, -kneeBend, 0.0f, 0.0f,
                pantsCol, 1.0f, 0.14f, 0.0f);
        // Chunky 3D sneaker at ankle
        float footY = kneeY - (float) Math.cos(kneeBend) * 2.35f;
        float footZ = -(float) Math.sin(kneeBend) * 2.35f + 0.55f;
        float shoeScale = superShoes ? 1.42f : 1.0f;
        drawChild(limbMat, meshBox, 0.0f, footY, footZ, 1.38f * shoeScale, 1.08f * shoeScale, 2.45f * shoeScale,
                -kneeBend * 0.5f, 0.0f, 0.0f, shoeCol, 1.0f, 0.35f, superShoes ? 0.25f : 0.0f);
        // Crisp white sneaker sole
        drawChild(limbMat, meshBox, 0.0f, footY - 0.52f * shoeScale, footZ, 1.48f * shoeScale, 0.42f * shoeScale,
                2.58f * shoeScale, -kneeBend * 0.5f, 0.0f, 0.0f, 0xFFFFFFFF, 1.0f, 0.25f, superShoes ? 0.25f : 0.0f);
    }

    private void drawRunnerTranslucent(boolean isHome) {
        float rx = isHome ? 0.0f : hdr.runnerX;
        float ry = isHome ? 0.0f : hdr.runnerY;
        float rz = isHome ? 0.0f : hdr.runnerZ;
        float gy = isHome ? 0.0f : hdr.groundY;

        // Crisp ground/roof contact shadow beneath runner
        float hAbove = Math.max(0.0f, ry - gy);
        float shScale = clamp(1.0f - hAbove / 55.0f, 0.25f, 1.0f);
        drawMesh(meshDisc, rx, gy + 0.22f, rz, 6.2f * shScale, 1.0f, 6.8f * shScale,
                0.0f, 0.0f, 0.0f, 0xFF141028, 0.42f * shScale, 0.0f, 0.0f);

        if (isHome) return;

        // Hoverboard neon underside glow
        if (hdr.boardT > 0.0f) {
            int bCol = BOARD_STRIPE_COLORS[Math.floorMod(hdr.selectedBoard, BOARD_STRIPE_COLORS.length)];
            drawMesh(meshDisc, rx, ry + 0.42f, rz - 1.2f, 5.5f, 1.0f, 11.5f,
                    0.0f, 0.0f, 0.0f, bCol, 0.36f, 0.0f, 1.0f);
        }

        // Jetpack paint exhaust flames
        if (hdr.jetpackT > 0.0f) {
            float fl = 1.0f + 0.28f * (float) Math.sin(hdr.time * 32.0f);
            drawMesh(meshSphere, rx - 1.0f, ry + 3.2f, rz - 3.6f, 2.2f * fl, 2.2f * fl, 6.2f * fl,
                    0.0f, 0.0f, 0.0f, 0xFFFF9A22, 0.72f, 0.0f, 1.0f);
            drawMesh(meshSphere, rx + 1.0f, ry + 3.2f, rz - 3.6f, 2.2f * fl, 2.2f * fl, 6.2f * fl,
                    0.0f, 0.0f, 0.0f, 0xFF44EEFF, 0.72f, 0.0f, 1.0f);
        }

        // Glowing cyan translucent 3D Shield energy sphere
        if (hdr.shieldT > 0.0f) {
            float p = 1.0f + 0.06f * (float) Math.sin(hdr.time * 8.0f);
            drawMesh(meshSphere, rx, ry + 5.6f, rz, 11.2f * p, 12.6f * p, 11.2f * p,
                    0.0f, hdr.time * 1.4f, 0.0f, 0xFF3CE8FF, 0.26f, 0.8f, 0.90f);
        }

        // Magnet energy pulse ring
        if (hdr.magnetT > 0.0f) {
            float p = 1.0f + 0.14f * (float) Math.sin(hdr.time * 10.0f);
            drawMesh(meshDisc, rx, ry + 5.0f, rz, 10.8f * p, 1.0f, 10.8f * p,
                    0.0f, hdr.time * 3.0f, 0.0f, 0xFFFF4662, 0.24f, 0.0f, 1.0f);
        }

        // Double Score golden aura glow
        if (hdr.doubleScoreT > 0.0f) {
            float p = 1.0f + 0.10f * (float) Math.sin(hdr.time * 9.0f);
            drawMesh(meshDisc, rx, ry + 0.55f, rz, 8.8f * p, 1.0f, 8.8f * p,
                    0.0f, 0.0f, 0.0f, 0xFFFFD838, 0.28f, 0.0f, 1.0f);
        }

        // Coin collect golden sparkle pop
        if (hdr.coinSparkleT > 0.01f) {
            float t = clamp(hdr.coinSparkleT * 2.5f, 0.0f, 1.0f);
            drawMesh(meshSphere, rx, ry + 6.2f, rz, 7.5f * t, 7.5f * t, 7.5f * t,
                    0.0f, 0.0f, 0.0f, 0xFFFFEE72, 0.26f * t, 0.0f, 1.0f);
        }
    }

    // -------------------------------------------------------------------------
    // 3D Inspector Guard & Bulldog
    // -------------------------------------------------------------------------

    private void drawChaserOpaque() {
        float gx = hdr.chaserX;
        float gy = hdr.chaserY;
        float gz = hdr.chaserZ;
        if (gz < curEyeZ + 1.5f) return;

        float phase = hdr.animPhase * 0.92f;
        float stride = (float) Math.sin(phase);
        float bob = 0.42f * (float) Math.abs(Math.cos(phase));

        // --- Uniformed Transit Guard ---
        setTransform(rootMat, gx, gy + 5.8f + bob, gz, 0.18f, 0.0f, 0.06f * stride);
        // Chunky navy uniform torso & belly
        drawChild(rootMat, meshCapsule, 0.0f, 1.3f, 0.0f, 4.4f, 4.8f, 3.4f, 0.0f, 0.0f, 0.0f,
                0xFF203A6E, 1.0f, 0.18f, 0.0f);
        // Gold belt & badge
        drawChild(rootMat, meshBox, 0.0f, -0.3f, 0.0f, 4.5f, 0.75f, 3.5f, 0.0f, 0.0f, 0.0f,
                0xFF231D22, 1.0f, 0.35f, 0.0f);
        drawChild(rootMat, meshBox, 0.0f, -0.3f, 1.75f, 1.0f, 0.9f, 0.3f, 0.0f, 0.0f, 0.0f,
                0xFFFFD032, 1.0f, 0.9f, 0.15f);
        // Head & peaked officer cap
        drawChild(rootMat, meshSphere, 0.0f, 5.0f, 0.15f, 3.0f, 3.0f, 2.9f, 0.0f, 0.0f, 0.0f,
                0xFFF0B48C, 1.0f, 0.18f, 0.0f);
        drawChild(rootMat, meshCapsule, 0.0f, 6.2f, 0.0f, 3.3f, 1.4f, 3.3f, 0.0f, 0.0f, 0.0f,
                0xFF1A2E5C, 1.0f, 0.25f, 0.0f);
        drawChild(rootMat, meshBox, 0.0f, 5.75f, 1.65f, 2.5f, 0.42f, 1.6f, 0.18f, 0.0f, 0.0f,
                0xFF141A26, 1.0f, 0.45f, 0.0f);
        // Guard arms & legs
        drawArticulatedArm(-2.5f, -stride * 0.8f, -0.18f, 0xFF203A6E, 0xFFF0B48C);
        drawArticulatedArm(2.5f, stride * 0.8f + 0.35f, 0.18f, 0xFF203A6E, 0xFFF0B48C);
        drawArticulatedLeg(-1.05f, stride * 0.82f, Math.max(0.15f, -stride * 0.7f + 0.25f), 0xFF182A52, 0xFF1E1E28, false);
        drawArticulatedLeg(1.05f, -stride * 0.82f, Math.max(0.15f, stride * 0.7f + 0.25f), 0xFF182A52, 0xFF1E1E28, false);

        // --- Stocky 3D Bulldog Trotting Beside the Guard ---
        float dx = gx + 5.2f;
        float dz = gz + 2.4f;
        float dPhase = hdr.animPhase * 1.45f;
        float dStride = (float) Math.sin(dPhase);
        float dBob = 0.32f * (float) Math.abs(Math.cos(dPhase));

        setTransform(rootMat, dx, gy + 2.3f + dBob, dz, 0.08f * dStride, 0.0f, 0.0f);
        // Broad tan/brown bulldog barrel torso
        drawChild(rootMat, meshCapsule, 0.0f, 0.2f, 0.0f, 2.6f, 4.4f, 2.5f, PI * 0.5f, 0.0f, 0.0f,
                0xFFC47E44, 1.0f, 0.15f, 0.0f);
        // Red studded collar
        drawChild(rootMat, meshBox, 0.0f, 0.45f, 1.55f, 2.4f, 2.1f, 0.7f, 0.0f, 0.0f, 0.0f,
                0xFFE63038, 1.0f, 0.35f, 0.0f);
        // Bulldog head, jowls & floppy ears
        drawChild(rootMat, meshSphere, 0.0f, 0.95f, 2.35f, 2.45f, 2.25f, 2.3f, 0.0f, 0.0f, 0.0f,
                0xFFC47E44, 1.0f, 0.15f, 0.0f);
        drawChild(rootMat, meshSphere, 0.0f, 0.60f, 3.35f, 1.55f, 1.15f, 1.1f, 0.0f, 0.0f, 0.0f,
                0xFF3A2824, 1.0f, 0.25f, 0.0f);
        drawChild(rootMat, meshBox, -1.25f, 1.35f, 2.25f, 0.55f, 1.25f, 0.85f, 0.0f, 0.0f, 0.28f,
                0xFF7D4826, 1.0f, 0.12f, 0.0f);
        drawChild(rootMat, meshBox, 1.25f, 1.35f, 2.25f, 0.55f, 1.25f, 0.85f, 0.0f, 0.0f, -0.28f,
                0xFF7D4826, 1.0f, 0.12f, 0.0f);
        // Four scampering bulldog legs
        drawChild(rootMat, meshCapsule, -0.95f, -1.25f, 1.25f, 0.82f, 2.1f, 0.82f, dStride * 0.7f, 0.0f, 0.0f,
                0xFFB36E38, 1.0f, 0.14f, 0.0f);
        drawChild(rootMat, meshCapsule, 0.95f, -1.25f, 1.25f, 0.82f, 2.1f, 0.82f, -dStride * 0.7f, 0.0f, 0.0f,
                0xFFB36E38, 1.0f, 0.14f, 0.0f);
        drawChild(rootMat, meshCapsule, -0.95f, -1.25f, -1.25f, 0.82f, 2.1f, 0.82f, -dStride * 0.7f, 0.0f, 0.0f,
                0xFFB36E38, 1.0f, 0.14f, 0.0f);
        drawChild(rootMat, meshCapsule, 0.95f, -1.25f, -1.25f, 0.82f, 2.1f, 0.82f, dStride * 0.7f, 0.0f, 0.0f,
                0xFFB36E38, 1.0f, 0.14f, 0.0f);
    }

    private void drawChaserShadows() {
        if (hdr.chaserZ < curEyeZ + 1.5f) return;
        drawMesh(meshDisc, hdr.chaserX, hdr.chaserY + 0.22f, hdr.chaserZ, 7.2f, 1.0f, 7.2f,
                0.0f, 0.0f, 0.0f, 0xFF141028, 0.40f, 0.0f, 0.0f);
        drawMesh(meshDisc, hdr.chaserX + 5.2f, hdr.chaserY + 0.22f, hdr.chaserZ + 2.4f, 4.6f, 1.0f, 5.4f,
                0.0f, 0.0f, 0.0f, 0xFF141028, 0.36f, 0.0f, 0.0f);
    }

    // -------------------------------------------------------------------------
    // Draw & Transform Helpers
    // -------------------------------------------------------------------------

    private void setTransform(float[] out, float tx, float ty, float tz, float rx, float ry, float rz) {
        Matrix.setIdentityM(out, 0);
        Matrix.translateM(out, 0, tx, ty, tz);
        if (ry != 0.0f) Matrix.rotateM(out, 0, ry * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
        if (rx != 0.0f) Matrix.rotateM(out, 0, rx * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
        if (rz != 0.0f) Matrix.rotateM(out, 0, rz * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
    }

    private void composeChild(float[] parent, float[] out, float tx, float ty, float tz, float rx, float ry, float rz) {
        System.arraycopy(parent, 0, out, 0, 16);
        Matrix.translateM(out, 0, tx, ty, tz);
        if (ry != 0.0f) Matrix.rotateM(out, 0, ry * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
        if (rx != 0.0f) Matrix.rotateM(out, 0, rx * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
        if (rz != 0.0f) Matrix.rotateM(out, 0, rz * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
    }

    private void drawChild(
            float[] parent, Mesh mesh,
            float tx, float ty, float tz,
            float sx, float sy, float sz,
            float rx, float ry, float rz,
            int argb, float alpha, float spec, float emissive
    ) {
        System.arraycopy(parent, 0, modelMat, 0, 16);
        Matrix.translateM(modelMat, 0, tx, ty, tz);
        if (ry != 0.0f) Matrix.rotateM(modelMat, 0, ry * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
        if (rx != 0.0f) Matrix.rotateM(modelMat, 0, rx * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
        if (rz != 0.0f) Matrix.rotateM(modelMat, 0, rz * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
        Matrix.scaleM(modelMat, 0, sx, sy, sz);
        submitMesh(mesh, argb, alpha, spec, emissive);
    }

    private void drawMesh(
            Mesh mesh,
            float tx, float ty, float tz,
            float sx, float sy, float sz,
            float rx, float ry, float rz,
            int argb, float alpha, float spec, float emissive
    ) {
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, tx, ty, tz);
        if (ry != 0.0f) Matrix.rotateM(modelMat, 0, ry * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
        if (rx != 0.0f) Matrix.rotateM(modelMat, 0, rx * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
        if (rz != 0.0f) Matrix.rotateM(modelMat, 0, rz * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
        Matrix.scaleM(modelMat, 0, sx, sy, sz);
        submitMesh(mesh, argb, alpha, spec, emissive);
    }

    private void submitMesh(Mesh mesh, int argb, float alpha, float spec, float emissive) {
        if (mesh == null) return;
        computeNormalMatrix(modelMat, normalMat);
        GLES30.glUniformMatrix4fv(wModelLoc, 1, false, modelMat, 0);
        GLES30.glUniformMatrix3fv(wNormalMatLoc, 1, false, normalMat, 0);

        final float inv255 = 1.0f / 255.0f;
        float r = ((argb >> 16) & 0xFF) * inv255;
        float g = ((argb >> 8) & 0xFF) * inv255;
        float b = (argb & 0xFF) * inv255;
        GLES30.glUniform4f(wColorLoc, r, g, b, alpha);
        GLES30.glUniform1f(wSpecLoc, spec);
        GLES30.glUniform1f(wEmissiveLoc, emissive);

        if (boundVbo != mesh.vboId) {
            boundVbo = mesh.vboId;
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.vboId);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0);
            GLES30.glEnableVertexAttribArray(1);
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12);
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, mesh.vertexCount);
    }

    /**
     * Left-handed world (+X right, +Y up, +Z forward) View-Projection matrix.
     * Upper-3x3 view determinant is -1, paired with glFrontFace(GL_CW) so all
     * standard right-handed outward procedural meshes cull accurately.
     */
    private void buildCameraVP(
            float[] outVp,
            float eyeX, float eyeY, float eyeZ,
            float yaw, float pitch, float roll,
            float fovYDeg, float aspect, float nearZ, float farZ
    ) {
        float sy = (float) Math.sin(yaw);
        float cy = (float) Math.cos(yaw);
        float sp = (float) Math.sin(pitch);
        float cp = (float) Math.cos(pitch);
        float sr = (float) Math.sin(roll);
        float cr = (float) Math.cos(roll);

        float fx = sy * cp;
        float fy = -sp;
        float fz = cy * cp;

        float rx0 = cy;
        float ry0 = 0.0f;
        float rz0 = -sy;

        float ux0 = sy * sp;
        float uy0 = cp;
        float uz0 = cy * sp;

        float rx = rx0 * cr + ux0 * sr;
        float ry = ry0 * cr + uy0 * sr;
        float rz = rz0 * cr + uz0 * sr;

        float ux = -rx0 * sr + ux0 * cr;
        float uy = -ry0 * sr + uy0 * cr;
        float uz = -rz0 * sr + uz0 * cr;

        viewMat[0] = rx;   viewMat[4] = ry;   viewMat[8] = rz;   viewMat[12] = -(rx * eyeX + ry * eyeY + rz * eyeZ);
        viewMat[1] = ux;   viewMat[5] = uy;   viewMat[9] = uz;   viewMat[13] = -(ux * eyeX + uy * eyeY + uz * eyeZ);
        viewMat[2] = -fx;  viewMat[6] = -fy;  viewMat[10] = -fz; viewMat[14] = (fx * eyeX + fy * eyeY + fz * eyeZ);
        viewMat[3] = 0.0f; viewMat[7] = 0.0f; viewMat[11] = 0.0f; viewMat[15] = 1.0f;

        Matrix.perspectiveM(projMat, 0, fovYDeg, aspect, nearZ, farZ);
        Matrix.multiplyMM(outVp, 0, projMat, 0, viewMat, 0);
    }

    /**
     * Computes cofactor (scaled inverse-transpose) of upper-left 3x3 of column-major 4x4 matrix
     * so non-uniform scales and hierarchical rotations produce exact lighting normals.
     */
    private static void computeNormalMatrix(float[] m, float[] n) {
        float m00 = m[0], m01 = m[4], m02 = m[8];
        float m10 = m[1], m11 = m[5], m12 = m[9];
        float m20 = m[2], m21 = m[6], m22 = m[10];

        n[0] = m11 * m22 - m12 * m21;
        n[1] = m12 * m20 - m10 * m22;
        n[2] = m10 * m21 - m11 * m20;

        n[3] = m02 * m21 - m01 * m22;
        n[4] = m00 * m22 - m02 * m20;
        n[5] = m01 * m20 - m00 * m21;

        n[6] = m01 * m12 - m02 * m11;
        n[7] = m02 * m10 - m00 * m12;
        n[8] = m00 * m11 - m01 * m10;
    }

    // -------------------------------------------------------------------------
    // Procedural 3D Mesh Generators (Right-Handed Outward Normals)
    // -------------------------------------------------------------------------

    private static Mesh buildBoxMesh(int zSegs) {
        MeshBuilder b = new MeshBuilder(24 + zSegs * 24);
        // Front face (z = -0.5, normal (0, 0, -1))
        b.flatQuad(-0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.0f, 0.0f, -1.0f);
        // Back face (z = +0.5, normal (0, 0, +1))
        b.flatQuad(0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.0f, 0.0f, 1.0f);

        for (int i = 0; i < zSegs; i++) {
            float z0 = -0.5f + (float) i / zSegs;
            float z1 = -0.5f + (float) (i + 1) / zSegs;
            // Top face (y = +0.5, normal (0, +1, 0))
            b.flatQuad(-0.5f, 0.5f, z0, -0.5f, 0.5f, z1, 0.5f, 0.5f, z1, 0.5f, 0.5f, z0, 0.0f, 1.0f, 0.0f);
            // Bottom face (y = -0.5, normal (0, -1, 0))
            b.flatQuad(-0.5f, -0.5f, z1, -0.5f, -0.5f, z0, 0.5f, -0.5f, z0, 0.5f, -0.5f, z1, 0.0f, -1.0f, 0.0f);
            // Left face (x = -0.5, normal (-1, 0, 0))
            b.flatQuad(-0.5f, -0.5f, z1, -0.5f, 0.5f, z1, -0.5f, 0.5f, z0, -0.5f, -0.5f, z0, -1.0f, 0.0f, 0.0f);
            // Right face (x = +0.5, normal (+1, 0, 0))
            b.flatQuad(0.5f, -0.5f, z0, 0.5f, 0.5f, z0, 0.5f, 0.5f, z1, 0.5f, -0.5f, z1, 1.0f, 0.0f, 0.0f);
        }
        return b.upload();
    }

    private static Mesh buildSphereMesh(int stacks, int slices) {
        MeshBuilder b = new MeshBuilder(stacks * slices * 6);
        for (int i = 0; i < stacks; i++) {
            float phi0 = PI * i / stacks;
            float phi1 = PI * (i + 1) / stacks;
            float y0 = (float) Math.cos(phi0);
            float r0 = (float) Math.sin(phi0);
            float y1 = (float) Math.cos(phi1);
            float r1 = (float) Math.sin(phi1);

            for (int j = 0; j < slices; j++) {
                float th0 = TWO_PI * j / slices;
                float th1 = TWO_PI * (j + 1) / slices;
                float c0 = (float) Math.cos(th0), s0 = (float) Math.sin(th0);
                float c1 = (float) Math.cos(th1), s1 = (float) Math.sin(th1);

                float x00 = r0 * c0, z00 = r0 * s0;
                float x01 = r0 * c1, z01 = r0 * s1;
                float x10 = r1 * c0, z10 = r1 * s0;
                float x11 = r1 * c1, z11 = r1 * s1;

                // Right-handed outward winding: (x00->x01->x11) and (x00->x11->x10)
                if (i > 0) {
                    b.tri(
                            x00 * 0.5f, y0 * 0.5f, z00 * 0.5f, x00, y0, z00,
                            x01 * 0.5f, y0 * 0.5f, z01 * 0.5f, x01, y0, z01,
                            x11 * 0.5f, y1 * 0.5f, z11 * 0.5f, x11, y1, z11
                    );
                }
                if (i < stacks - 1) {
                    b.tri(
                            x00 * 0.5f, y0 * 0.5f, z00 * 0.5f, x00, y0, z00,
                            x11 * 0.5f, y1 * 0.5f, z11 * 0.5f, x11, y1, z11,
                            x10 * 0.5f, y1 * 0.5f, z10 * 0.5f, x10, y1, z10
                    );
                }
            }
        }
        return b.upload();
    }

    private static Mesh buildCapsuleMesh(int slices, int capRings) {
        // Unit capsule: radius 0.5, total height 1.0 (cylinder height 0.5 + two 0.25-tall dome caps)
        int totalRings = capRings * 2 + 1;
        float[] ringY = new float[totalRings + 1];
        float[] ringR = new float[totalRings + 1];
        float[] ringNy = new float[totalRings + 1];
        float[] ringNr = new float[totalRings + 1];

        int idx = 0;
        for (int i = 0; i <= capRings; i++) {
            float a = (PI * 0.5f) * i / capRings;
            float ca = (float) Math.cos(a);
            float sa = (float) Math.sin(a);
            ringY[idx] = 0.25f + 0.25f * ca;
            ringR[idx] = 0.5f * sa;
            ringNy[idx] = ca;
            ringNr[idx] = sa;
            idx++;
        }
        for (int i = 0; i <= capRings; i++) {
            float a = (PI * 0.5f) * i / capRings;
            float ca = (float) Math.cos(a);
            float sa = (float) Math.sin(a);
            ringY[idx] = -0.25f - 0.25f * sa;
            ringR[idx] = 0.5f * ca;
            ringNy[idx] = -sa;
            ringNr[idx] = ca;
            idx++;
        }

        MeshBuilder b = new MeshBuilder(totalRings * slices * 6);
        for (int i = 0; i < totalRings; i++) {
            for (int j = 0; j < slices; j++) {
                float th0 = TWO_PI * j / slices;
                float th1 = TWO_PI * (j + 1) / slices;
                float c0 = (float) Math.cos(th0), s0 = (float) Math.sin(th0);
                float c1 = (float) Math.cos(th1), s1 = (float) Math.sin(th1);

                float x00 = ringR[i] * c0, y00 = ringY[i], z00 = ringR[i] * s0;
                float x01 = ringR[i] * c1, y01 = ringY[i], z01 = ringR[i] * s1;
                float x10 = ringR[i + 1] * c0, y10 = ringY[i + 1], z10 = ringR[i + 1] * s0;
                float x11 = ringR[i + 1] * c1, y11 = ringY[i + 1], z11 = ringR[i + 1] * s1;

                float nx00 = ringNr[i] * c0, ny00 = ringNy[i], nz00 = ringNr[i] * s0;
                float nx01 = ringNr[i] * c1, ny01 = ringNy[i], nz01 = ringNr[i] * s1;
                float nx10 = ringNr[i + 1] * c0, ny10 = ringNy[i + 1], nz10 = ringNr[i + 1] * s0;
                float nx11 = ringNr[i + 1] * c1, ny11 = ringNy[i + 1], nz11 = ringNr[i + 1] * s1;

                if (i > 0) {
                    b.tri(x00, y00, z00, nx00, ny00, nz00, x01, y01, z01, nx01, ny01, nz01, x11, y11, z11, nx11, ny11, nz11);
                }
                if (i < totalRings - 1) {
                    b.tri(x00, y00, z00, nx00, ny00, nz00, x11, y11, z11, nx11, ny11, nz11, x10, y10, z10, nx10, ny10, nz10);
                }
            }
        }
        return b.upload();
    }

    private static Mesh buildCoinMesh(int segs) {
        // Beveled gold coin oriented in XY plane (thickness along Z), radius 0.5
        MeshBuilder b = new MeshBuilder(segs * 24);
        float rOuter = 0.50f;
        float rBevel = 0.42f;
        float halfZ = 0.13f;
        float bevelZ = 0.085f;
        float bn = 0.7071f;

        for (int i = 0; i < segs; i++) {
            float a0 = TWO_PI * i / segs;
            float a1 = TWO_PI * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            // Front face (-Z, normal (0, 0, -1))
            b.tri(0.0f, 0.0f, -halfZ, 0.0f, 0.0f, -1.0f,
                    c1 * rBevel, s1 * rBevel, -halfZ, 0.0f, 0.0f, -1.0f,
                    c0 * rBevel, s0 * rBevel, -halfZ, 0.0f, 0.0f, -1.0f);
            // Front bevel
            b.tri(c0 * rBevel, s0 * rBevel, -halfZ, c0 * bn, s0 * bn, -bn,
                    c1 * rOuter, s1 * rOuter, -bevelZ, c1 * bn, s1 * bn, -bn,
                    c0 * rOuter, s0 * rOuter, -bevelZ, c0 * bn, s0 * bn, -bn);
            b.tri(c0 * rBevel, s0 * rBevel, -halfZ, c0 * bn, s0 * bn, -bn,
                    c1 * rBevel, s1 * rBevel, -halfZ, c1 * bn, s1 * bn, -bn,
                    c1 * rOuter, s1 * rOuter, -bevelZ, c1 * bn, s1 * bn, -bn);

            // Outer cylindrical rim
            b.tri(c0 * rOuter, s0 * rOuter, -bevelZ, c0, s0, 0.0f,
                    c1 * rOuter, s1 * rOuter, bevelZ, c1, s1, 0.0f,
                    c0 * rOuter, s0 * rOuter, bevelZ, c0, s0, 0.0f);
            b.tri(c0 * rOuter, s0 * rOuter, -bevelZ, c0, s0, 0.0f,
                    c1 * rOuter, s1 * rOuter, -bevelZ, c1, s1, 0.0f,
                    c1 * rOuter, s1 * rOuter, bevelZ, c1, s1, 0.0f);

            // Back bevel
            b.tri(c0 * rOuter, s0 * rOuter, bevelZ, c0 * bn, s0 * bn, bn,
                    c1 * rBevel, s1 * rBevel, halfZ, c1 * bn, s1 * bn, bn,
                    c0 * rBevel, s0 * rBevel, halfZ, c0 * bn, s0 * bn, bn);
            b.tri(c0 * rOuter, s0 * rOuter, bevelZ, c0 * bn, s0 * bn, bn,
                    c1 * rOuter, s1 * rOuter, bevelZ, c1 * bn, s1 * bn, bn,
                    c1 * rBevel, s1 * rBevel, halfZ, c1 * bn, s1 * bn, bn);

            // Back face (+Z, normal (0, 0, +1))
            b.tri(0.0f, 0.0f, halfZ, 0.0f, 0.0f, 1.0f,
                    c0 * rBevel, s0 * rBevel, halfZ, 0.0f, 0.0f, 1.0f,
                    c1 * rBevel, s1 * rBevel, halfZ, 0.0f, 0.0f, 1.0f);
        }
        return b.upload();
    }

    private static Mesh buildRampMesh(int zSegs) {
        // Sloped wedge rising linearly from y = 0 at z = -0.5 to y = 1 at z = +0.5
        MeshBuilder b = new MeshBuilder(zSegs * 24 + 12);
        float slopeNy = 0.7071f;
        float slopeNz = -0.7071f;

        for (int i = 0; i < zSegs; i++) {
            float t0 = (float) i / zSegs;
            float t1 = (float) (i + 1) / zSegs;
            float z0 = -0.5f + t0;
            float z1 = -0.5f + t1;
            float y0 = t0;
            float y1 = t1;

            // Sloped top deck (normal tilted up & back toward camera)
            b.flatQuad(-0.5f, y0, z0, -0.5f, y1, z1, 0.5f, y1, z1, 0.5f, y0, z0, 0.0f, slopeNy, slopeNz);
            // Bottom face
            b.flatQuad(-0.5f, 0.0f, z1, -0.5f, 0.0f, z0, 0.5f, 0.0f, z0, 0.5f, 0.0f, z1, 0.0f, -1.0f, 0.0f);
            // Left vertical wall
            b.flatQuad(-0.5f, 0.0f, z1, -0.5f, y1, z1, -0.5f, y0, z0, -0.5f, 0.0f, z0, -1.0f, 0.0f, 0.0f);
            // Right vertical wall
            b.flatQuad(0.5f, 0.0f, z0, 0.5f, y0, z0, 0.5f, y1, z1, 0.5f, 0.0f, z1, 1.0f, 0.0f, 0.0f);
        }
        // Back vertical face at z = +0.5
        b.flatQuad(0.5f, 0.0f, 0.5f, 0.5f, 1.0f, 0.5f, -0.5f, 1.0f, 0.5f, -0.5f, 0.0f, 0.5f, 0.0f, 0.0f, 1.0f);
        return b.upload();
    }

    private static Mesh buildHoverboardMesh(int segs) {
        // Sleek rounded surfboard/hoverboard deck in XZ plane, thickness along Y
        MeshBuilder b = new MeshBuilder(segs * 18);
        float hy = 0.5f;
        for (int i = 0; i < segs; i++) {
            float a0 = TWO_PI * i / segs;
            float a1 = TWO_PI * (i + 1) / segs;
            float x0 = 0.5f * (float) Math.cos(a0);
            float z0 = 0.5f * (float) Math.sin(a0);
            float x1 = 0.5f * (float) Math.cos(a1);
            float z1 = 0.5f * (float) Math.sin(a1);
            float lift0 = z0 * z0 * 0.55f;
            float lift1 = z1 * z1 * 0.55f;

            // Top deck (y = +hy, outward normal +Y)
            b.tri(0.0f, hy, 0.0f, 0.0f, 1.0f, 0.0f,
                    x1, hy + lift1, z1, 0.0f, 1.0f, 0.0f,
                    x0, hy + lift0, z0, 0.0f, 1.0f, 0.0f);
            // Bottom deck (y = -hy, outward normal -Y)
            b.tri(0.0f, -hy, 0.0f, 0.0f, -1.0f, 0.0f,
                    x0, -hy + lift0, z0, 0.0f, -1.0f, 0.0f,
                    x1, -hy + lift1, z1, 0.0f, -1.0f, 0.0f);
            // Side rim
            float nx0 = (float) Math.cos(a0), nz0 = (float) Math.sin(a0);
            float nx1 = (float) Math.cos(a1), nz1 = (float) Math.sin(a1);
            b.tri(x0, -hy + lift0, z0, nx0, 0.0f, nz0,
                    x0, hy + lift0, z0, nx0, 0.0f, nz0,
                    x1, hy + lift1, z1, nx1, 0.0f, nz1);
            b.tri(x0, -hy + lift0, z0, nx0, 0.0f, nz0,
                    x1, hy + lift1, z1, nx1, 0.0f, nz1,
                    x1, -hy + lift1, z1, nx1, 0.0f, nz1);
        }
        return b.upload();
    }

    private static Mesh buildDiscMesh(int segs) {
        MeshBuilder b = new MeshBuilder(segs * 3);
        for (int i = 0; i < segs; i++) {
            float a0 = TWO_PI * i / segs;
            float a1 = TWO_PI * (i + 1) / segs;
            float x0 = 0.5f * (float) Math.cos(a0);
            float z0 = 0.5f * (float) Math.sin(a0);
            float x1 = 0.5f * (float) Math.cos(a1);
            float z1 = 0.5f * (float) Math.sin(a1);
            b.tri(0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f,
                    x1, 0.0f, z1, 0.0f, 1.0f, 0.0f,
                    x0, 0.0f, z0, 0.0f, 1.0f, 0.0f);
        }
        return b.upload();
    }

    private static Mesh buildDiamondMesh() {
        MeshBuilder b = new MeshBuilder(24);
        float r = 0.5f;
        float[] px = { r, 0.0f, -r, 0.0f };
        float[] pz = { 0.0f, r, 0.0f, -r };
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            float nx = (px[i] + px[j]) * 1.15f;
            float nz = (pz[i] + pz[j]) * 1.15f;
            float invLen = 1.0f / (float) Math.sqrt(nx * nx + 0.56f + nz * nz);
            // Upper pyramid facet
            b.tri(0.0f, r, 0.0f, nx * invLen, 0.75f * invLen, nz * invLen,
                    px[j], 0.0f, pz[j], nx * invLen, 0.75f * invLen, nz * invLen,
                    px[i], 0.0f, pz[i], nx * invLen, 0.75f * invLen, nz * invLen);
            // Lower pyramid facet
            b.tri(0.0f, -r, 0.0f, nx * invLen, -0.75f * invLen, nz * invLen,
                    px[i], 0.0f, pz[i], nx * invLen, -0.75f * invLen, nz * invLen,
                    px[j], 0.0f, pz[j], nx * invLen, -0.75f * invLen, nz * invLen);
        }
        return b.upload();
    }

    // -------------------------------------------------------------------------
    // Shader & Color Utilities
    // -------------------------------------------------------------------------

    private static int linkProgram(String vertSrc, String fragSrc) {
        int vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc);
        int fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc);
        int prog = GLES30.glCreateProgram();
        GLES30.glAttachShader(prog, vs);
        GLES30.glAttachShader(prog, fs);
        GLES30.glLinkProgram(prog);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        return prog;
    }

    private static int compileShader(int type, String src) {
        int shader = GLES30.glCreateShader(type);
        GLES30.glShaderSource(shader, src);
        GLES30.glCompileShader(shader);
        return shader;
    }

    private static void setUniformRgb(int loc, int argb) {
        final float inv255 = 1.0f / 255.0f;
        GLES30.glUniform3f(
                loc,
                ((argb >> 16) & 0xFF) * inv255,
                ((argb >> 8) & 0xFF) * inv255,
                (argb & 0xFF) * inv255
        );
    }

    private static int lerpArgb(int a, int b, float t) {
        float c = clamp(t, 0.0f, 1.0f);
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) (ar + (br - ar) * c);
        int g = (int) (ag + (bg - ag) * c);
        int bl = (int) (ab + (bb - ab) * c);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static int darkenArgb(int argb, float factor) {
        int r = (int) (((argb >> 16) & 0xFF) * factor);
        int g = (int) (((argb >> 8) & 0xFF) * factor);
        int b = (int) ((argb & 0xFF) * factor);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float hash01(int n) {
        int x = n * 0x27D4EB2D;
        x ^= (x >>> 15);
        x *= 0x85EBCA6B;
        x ^= (x >>> 13);
        return (x & 0xFFFF) / 65535.0f;
    }
}
