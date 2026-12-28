package com.railrush.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/**
 * Rail Rush — Fullscreen portrait Android Activity.
 * Bright glossy cartoon Subway Surfers styling with zero AndroidX dependencies.
 */
public final class MainActivity extends Activity implements GameRenderer.HudListener {
    private static final String PREFS_NAME = "rail_rush_prefs";
    private static final String KEY_PROFILE = "save_profile_v1";

    private static final float BOARD_DURATION_SEC = 30.0f;
    private static final float SHIELD_DURATION_SEC = 10.0f;
    private static final float POGO_DURATION_SEC = 4.0f;

    private static final String[] RUNNER_NAMES = {
            "Dash", "Nova", "Volt", "Jade", "Blaze", "Echo", "Pixel", "Apex"
    };
    private static final String[] RUNNER_SUBS = {
            "Starter Runner", "1,500 Coins", "3,000 Coins", "5,000 Coins",
            "8,000 Coins", "12,000 Coins", "18,000 Coins", "25,000 Coins"
    };
    private static final String[] BOARD_NAMES = {
            "Classic Railer", "Sky Hopper", "Low Rider", "Nitro Bolt",
            "Turbo Glide", "Twin Wing", "Aero Float", "Blink Rail"
    };
    private static final String[] BOARD_POWERS = {
            "Standard Shield • Starter", "Super Jump • 2,000 Coins", "Stay Low • 4,000 Coins", "Super Speed • 6,000 Coins",
            "Speed Boost • 8,000 Coins", "Double Jump • 12,000 Coins", "Smooth Drift • 15,000 Coins", "Zap Sideways • 20,000 Coins"
    };
    private static final String[] CITY_NAMES = {
            "Sunny Yard", "Starfall Junction", "Ember Foundry",
            "Overgrowth Line", "Cobalt Terminus", "Duskbell Crossing"
    };
    private static final String[] CITY_SUBS = {
            "Bright sunlit tracks, graffiti trains & city skyline",
            "Violet nebula & meteor starfields",
            "Molten tracks & ember sky",
            "Overgrown subway & emerald vines",
            "Cobalt skyline & twilight frost",
            "Lantern dusk & snowbound express"
    };
    private static final String[] MODE_NAMES = {
            "Classic Endless", "Time Attack", "Floor Is Lava", "Mystery Hurdles"
    };
    private static final String[] MISSION_LABELS = {
            "Collect coins", "Jump", "Roll", "Dodge barriers", "Ride hoverboards",
            "Score in one run", "Grab power-ups", "Land on train roofs", "Stumble into bushes"
    };
    private static final String[] DAILY_WORDS = {
            "RAIL", "SPARK", "DEPOT", "SIGNAL", "RUSH",
            "CARGO", "TUNNEL", "BOLT", "TRACK", "SWITCH"
    };

    private static String missionSlotLabel(int setNum, int slot) {
        int clamped = Math.max(1, Math.min(30, setNum)) - 1;
        int round = clamped / 9;
        int offset = (slot == 0) ? 0 : (slot == 1 ? (2 + round) : (6 + (round % 3)));
        return MISSION_LABELS[(clamped + offset) % 9];
    }

    private static final class PowerBarRow {
        final LinearLayout container;
        final TextView label;
        final View fillView;
        final int maxBarPx;

        PowerBarRow(LinearLayout container, TextView label, View fillView, int maxBarPx) {
            this.container = container;
            this.label = label;
            this.fillView = fillView;
            this.maxBarPx = maxBarPx;
        }
    }

    private final Object handleLock = new Object();
    private long nativeHandle = 0L;
    private GLSurfaceView glView;
    private GameRenderer renderer;
    private AudioSynth audioSynth;
    private FrameLayout overlayRoot;

    // Swipe & double-tap gesture state
    private float touchStartX = 0f;
    private float touchStartY = 0f;
    private boolean swipeFired = false;
    private long lastTapMs = 0L;

    // Cached HUD state & live in-run HUD views (avoid rebuilding views at 20Hz)
    private int currentRenderedScreen = -1;
    private int lastUiSignature = 0;
    private volatile NativeBridge.HudSnapshot latestHud = null;

    // Live references for SCREEN_PLAYING / SCREEN_ENTER_RUN
    private TextView hudScoreTxt;
    private TextView hudMultTxt;
    private TextView hudCoinsTxt;
    private TextView hudTimerTxt;
    private TextView hudStumbleTxt;
    private PowerBarRow pwJetpack;
    private PowerBarRow pwSneakers;
    private PowerBarRow pwMagnet;
    private PowerBarRow pwDouble;
    private PowerBarRow pwBoard;
    private PowerBarRow pwShield;
    private PowerBarRow pwPogo;
    private Button hudHeadstartBtn;
    private Button hudBoosterBtn;
    private Button hudBoardBtn;
    private TextView countdownNumTxt;
    private TextView saveMeTimerTxt;
    private Button saveMeAcceptBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersiveUi();

        synchronized (handleLock) {
            nativeHandle = NativeBridge.nativeCreate();
            restoreProfileLocked();
        }

        audioSynth = new AudioSynth();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(38, 158, 255));

        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(3);
        renderer = new GameRenderer(handleLock, nativeHandle, audioSynth, this);
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        glView.setOnTouchListener(this::handleGameTouch);

        overlayRoot = new FrameLayout(this);

        root.addView(glView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        root.addView(overlayRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveUi();
        if (glView != null) {
            glView.onResume();
        }
    }

    @Override
    protected void onPause() {
        synchronized (handleLock) {
            persistProfileLocked();
        }
        if (glView != null) {
            glView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        synchronized (handleLock) {
            persistProfileLocked();
            if (renderer != null) {
                renderer.clearHandle();
            }
            if (nativeHandle != 0L) {
                NativeBridge.nativeDestroy(nativeHandle);
                nativeHandle = 0L;
            }
        }
        if (audioSynth != null) {
            audioSynth.shutdown();
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveUi() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        );
    }

    private void persistProfileLocked() {
        if (nativeHandle == 0L) return;
        ByteBuffer buf = ByteBuffer.allocateDirect(NativeBridge.SAVE_PROFILE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        if (NativeBridge.nativeSaveState(nativeHandle, buf) != 0) {
            byte[] raw = new byte[NativeBridge.SAVE_PROFILE_BYTES];
            buf.position(0);
            buf.get(raw);
            String encoded = Base64.encodeToString(raw, Base64.NO_WRAP);
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putString(KEY_PROFILE, encoded).apply();
        }
    }

    private void restoreProfileLocked() {
        if (nativeHandle == 0L) return;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String encoded = prefs.getString(KEY_PROFILE, null);
        if (encoded == null || encoded.isEmpty()) return;
        try {
            byte[] raw = Base64.decode(encoded, Base64.DEFAULT);
            if (raw.length == NativeBridge.SAVE_PROFILE_BYTES) {
                ByteBuffer buf = ByteBuffer.allocateDirect(NativeBridge.SAVE_PROFILE_BYTES)
                        .order(ByteOrder.LITTLE_ENDIAN);
                buf.put(raw);
                buf.position(0);
                NativeBridge.nativeLoadState(nativeHandle, buf);
            }
        } catch (Throwable ignored) {
            // Ignore malformed preference payload
        }
    }

    private void sendInput(int action) {
        synchronized (handleLock) {
            if (nativeHandle != 0L) {
                NativeBridge.nativeInput(nativeHandle, action);
            }
        }
    }

    private void sendUiAction(int op, int arg) {
        synchronized (handleLock) {
            if (nativeHandle != 0L) {
                NativeBridge.nativeUiAction(nativeHandle, op, arg);
                if (op == NativeBridge.UI_BUY_CONSUMABLE
                        || op == NativeBridge.UI_BUY_UPGRADE
                        || op == NativeBridge.UI_SELECT_OR_BUY_CHAR
                        || op == NativeBridge.UI_SELECT_OR_BUY_BOARD
                        || op == NativeBridge.UI_SELECT_CITY
                        || op == NativeBridge.UI_SELECT_MODE
                        || op == NativeBridge.UI_OPEN_BOX
                        || op == NativeBridge.UI_TOGGLE_SFX
                        || op == NativeBridge.UI_TOGGLE_MUSIC) {
                    persistProfileLocked();
                }
            }
        }
    }

    private boolean handleGameTouch(View v, MotionEvent ev) {
        NativeBridge.HudSnapshot h = latestHud;
        boolean onHome = (h != null && h.screen == NativeBridge.SCREEN_HOME);
        int minDim = Math.min(v.getWidth(), v.getHeight());
        float threshold = Math.max(28f, minDim * 0.10f);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchStartX = ev.getX();
                touchStartY = ev.getY();
                swipeFired = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!onHome && !swipeFired) {
                    float dx = ev.getX() - touchStartX;
                    float dy = ev.getY() - touchStartY;
                    float ax = Math.abs(dx);
                    float ay = Math.abs(dy);
                    if (ax >= threshold || ay >= threshold) {
                        swipeFired = true;
                        if (ax >= ay) {
                            sendInput(dx < 0 ? NativeBridge.INPUT_LEFT : NativeBridge.INPUT_RIGHT);
                        } else {
                            sendInput(dy < 0 ? NativeBridge.INPUT_UP : NativeBridge.INPUT_DOWN);
                        }
                    }
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (onHome) {
                    sendUiAction(NativeBridge.UI_START_RUN, 0);
                } else if (!swipeFired) {
                    long now = System.currentTimeMillis();
                    if (now - lastTapMs <= 300L) {
                        lastTapMs = 0L;
                        sendInput(NativeBridge.INPUT_HOVERBOARD);
                    } else {
                        lastTapMs = now;
                    }
                }
                return true;

            default:
                return false;
        }
    }

    @Override
    public void onHudUpdate(final NativeBridge.HudSnapshot hud) {
        runOnUiThread(() -> renderHudOverlay(hud));
    }

    private void renderHudOverlay(NativeBridge.HudSnapshot h) {
        latestHud = h;
        int scr = h.screen;

        if (scr == NativeBridge.SCREEN_PLAYING || scr == NativeBridge.SCREEN_ENTER_RUN) {
            if (currentRenderedScreen != NativeBridge.SCREEN_PLAYING) {
                currentRenderedScreen = NativeBridge.SCREEN_PLAYING;
                buildPlayingHud();
            }
            updatePlayingHud(h);
            return;
        }

        if (scr == NativeBridge.SCREEN_RESUME_COUNTDOWN) {
            if (currentRenderedScreen != scr) {
                currentRenderedScreen = scr;
                buildCountdownOverlay();
            }
            if (countdownNumTxt != null) {
                int n = h.countdownT <= 0f ? 0 : (h.countdownT <= 1f ? 1 : (h.countdownT <= 2f ? 2 : 3));
                countdownNumTxt.setText(String.valueOf(n));
            }
            return;
        }

        if (scr == NativeBridge.SCREEN_SAVE_ME) {
            if (currentRenderedScreen != scr) {
                currentRenderedScreen = scr;
                buildSaveMeOverlay(h);
            }
            if (saveMeTimerTxt != null) {
                saveMeTimerTxt.setText(String.format(Locale.US, "TIME LEFT: %.1fs  •  KEYS: %d", Math.max(0f, h.saveMeT), h.keys));
            }
            if (saveMeAcceptBtn != null) {
                saveMeAcceptBtn.setText("SAVE ME (" + h.saveMeKeyCost + " KEYS)");
            }
            return;
        }

        int sig = computeMenuSignature(h);
        if (currentRenderedScreen == scr && sig == lastUiSignature) {
            return;
        }
        currentRenderedScreen = scr;
        lastUiSignature = sig;

        switch (scr) {
            case NativeBridge.SCREEN_HOME:
                buildHomeOverlay(h);
                break;
            case NativeBridge.SCREEN_PAUSED:
                buildPausedOverlay(h);
                break;
            case NativeBridge.SCREEN_GAME_OVER:
                buildGameOverOverlay(h);
                break;
            case NativeBridge.SCREEN_SHOP:
                buildShopOverlay(h);
                break;
            case NativeBridge.SCREEN_CHARACTERS:
                buildCharactersOverlay(h);
                break;
            case NativeBridge.SCREEN_BOARDS:
                buildBoardsOverlay(h);
                break;
            case NativeBridge.SCREEN_MISSIONS:
                buildMissionsOverlay(h);
                break;
            case NativeBridge.SCREEN_CITIES:
                buildCitiesOverlay(h);
                break;
            case NativeBridge.SCREEN_SETTINGS:
                buildSettingsOverlay(h);
                break;
            default:
                buildHomeOverlay(h);
                break;
        }
    }

    private int computeMenuSignature(NativeBridge.HudSnapshot h) {
        int s = h.screen;
        s = 31 * s + h.mode;
        s = 31 * s + h.city;
        s = 31 * s + h.score;
        s = 31 * s + h.highScore;
        s = 31 * s + h.totalCoins;
        s = 31 * s + h.keys;
        s = 31 * s + h.hoverboards;
        s = 31 * s + h.headstarts;
        s = 31 * s + h.scoreBoosters;
        s = 31 * s + h.mysteryBoxesQueued;
        s = 31 * s + h.selectedChar;
        s = 31 * s + h.selectedBoard;
        s = 31 * s + h.ownedCharsMask;
        s = 31 * s + h.ownedBoardsMask;
        s = 31 * s + h.missionSet;
        s = 31 * s + h.missionDoneMask;
        s = 31 * s + h.m0Prog + h.m1Prog + h.m2Prog;
        s = 31 * s + h.wordMask + h.wordStreak;
        s = 31 * s + h.upgJetpack + (h.upgSneakers << 4) + (h.upgMagnet << 8) + (h.upgDouble << 12);
        s = 31 * s + h.sfxEnabled + (h.musicEnabled << 1);
        s = 31 * s + h.lastBoxRewardKind + (h.lastBoxRewardAmt << 4);
        return s;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBg(int fillColor, int strokeColor, int radiusDp) {
        return roundedBg(fillColor, strokeColor, 2, radiusDp);
    }

    private GradientDrawable roundedBg(int fillColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0 && strokeDp > 0) {
            gd.setStroke(dp(strokeDp), strokeColor);
        }
        return gd;
    }

    private GradientDrawable glossyBg(int topColor, int bottomColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, bottomColor}
        );
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0 && strokeDp > 0) {
            gd.setStroke(dp(strokeDp), strokeColor);
        }
        return gd;
    }

    private TextView makeText(String txt, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.SANS_SERIF, bold ? Typeface.BOLD : Typeface.NORMAL);
        return tv;
    }

    private Button makeButton(String label, int bgColor, int fgColor, View.OnClickListener listener) {
        int top = brighten(bgColor, 1.18f);
        int bot = darken(bgColor, 0.86f);
        return makeGlossyButton(label, top, bot, fgColor, Color.argb(190, 255, 255, 255), 12, listener);
    }

    private Button makeGlossyButton(
            String label,
            int topColor,
            int bottomColor,
            int fgColor,
            int borderColor,
            int radiusDp,
            View.OnClickListener listener
    ) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fgColor);
        b.setAllCaps(false);
        b.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        b.setTextSize(14f);
        b.setBackground(glossyBg(topColor, bottomColor, borderColor, 2, radiusDp));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setOnClickListener(listener);
        return b;
    }

    private static int brighten(int color, float factor) {
        int a = Color.alpha(color);
        int r = Math.min(255, Math.round(Color.red(color) * factor));
        int g = Math.min(255, Math.round(Color.green(color) * factor));
        int b = Math.min(255, Math.round(Color.blue(color) * factor));
        return Color.argb(a, r, g, b);
    }

    private static int darken(int color, float factor) {
        int a = Color.alpha(color);
        int r = Math.max(0, Math.round(Color.red(color) * factor));
        int g = Math.max(0, Math.round(Color.green(color) * factor));
        int b = Math.max(0, Math.round(Color.blue(color) * factor));
        return Color.argb(a, r, g, b);
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int marginBottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.bottomMargin = dp(marginBottomDp);
        return p;
    }

    private TextView makeCurrencyPill(String text, int topCol, int botCol, int borderCol, int textCol) {
        TextView tv = makeText(text, 11.5f, textCol, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(9), dp(5), dp(9), dp(5));
        tv.setBackground(glossyBg(topCol, botCol, borderCol, 2, 16));
        return tv;
    }

    private LinearLayout makeModalHeader(String title, NativeBridge.HudSnapshot h) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(9), dp(10), dp(9));
        bar.setBackground(glossyBg(
                Color.argb(245, 42, 134, 240),
                Color.argb(245, 22, 94, 198),
                Color.rgb(255, 224, 64), 2, 16));

        Button back = makeGlossyButton("< HOME",
                Color.rgb(255, 168, 42), Color.rgb(232, 118, 14),
                Color.WHITE, Color.rgb(255, 242, 196), 11,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_HOME));
        bar.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        mid.addView(makeText(title, 16.5f, Color.rgb(255, 234, 72), true));
        mid.addView(makeText("COINS " + h.totalCoins + "  •  KEYS " + h.keys + "  •  BOARDS " + h.hoverboards,
                11.5f, Color.rgb(236, 248, 255), true));
        bar.addView(mid, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));
        return bar;
    }

    private void buildHomeOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(16), dp(14), dp(16));

        // Bright glossy top currency pills (no dark screen tint)
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pillLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pillLp1.rightMargin = dp(5);
        LinearLayout.LayoutParams pillLpLast = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        stats.addView(makeCurrencyPill("BEST " + h.highScore,
                Color.rgb(54, 152, 255), Color.rgb(20, 102, 214), Color.rgb(220, 246, 255), Color.WHITE), pillLp1);
        stats.addView(makeCurrencyPill("COINS " + h.totalCoins,
                Color.rgb(255, 224, 58), Color.rgb(245, 174, 14), Color.rgb(255, 248, 196), Color.rgb(44, 24, 4)), pillLp1);
        stats.addView(makeCurrencyPill("KEYS " + h.keys,
                Color.rgb(34, 206, 255), Color.rgb(12, 148, 224), Color.rgb(220, 248, 255), Color.WHITE), pillLp1);
        stats.addView(makeCurrencyPill("BRDS " + h.hoverboards,
                Color.rgb(162, 98, 252), Color.rgb(112, 54, 214), Color.rgb(232, 218, 255), Color.WHITE), pillLpLast);
        root.addView(stats, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 10));

        // Compact bold golden/sky-blue "RAIL RUSH" title header
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(dp(18), dp(10), dp(18), dp(10));
        hero.setBackground(glossyBg(
                Color.argb(232, 38, 142, 252),
                Color.argb(232, 18, 96, 208),
                Color.rgb(255, 220, 42), 3, 20));
        TextView title = makeText("RAIL RUSH", 34f, Color.rgb(255, 230, 52), true);
        title.setGravity(Gravity.CENTER);
        title.setShadowLayer(4f, 0f, 3f, Color.rgb(10, 42, 108));
        hero.addView(title);
        String cityStr = CITY_NAMES[Math.max(0, Math.min(CITY_NAMES.length - 1, h.city))];
        String modeStr = MODE_NAMES[Math.max(0, Math.min(MODE_NAMES.length - 1, h.mode))];
        hero.addView(makeText(cityStr + "  •  " + modeStr + "  •  x" + h.baseMultiplier,
                12.5f, Color.rgb(240, 250, 255), true));
        String rName = RUNNER_NAMES[Math.max(0, Math.min(RUNNER_NAMES.length - 1, h.selectedChar))];
        String bName = BOARD_NAMES[Math.max(0, Math.min(BOARD_NAMES.length - 1, h.selectedBoard))];
        hero.addView(makeText(rName + "  |  " + bName, 11.5f, Color.rgb(210, 240, 255), true));
        root.addView(hero, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));

        // Unobstructed sunny 3D rail-yard tap zone — tap anywhere on the 3D canvas to start immediately!
        LinearLayout tapArea = new LinearLayout(this);
        tapArea.setOrientation(LinearLayout.VERTICAL);
        tapArea.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tapArea.setPadding(dp(12), dp(8), dp(12), dp(12));
        tapArea.setOnClickListener(v -> sendUiAction(NativeBridge.UI_START_RUN, 0));

        Button playBtn = makeGlossyButton(
                "TAP TO PLAY",
                Color.rgb(46, 232, 118),
                Color.rgb(16, 178, 76),
                Color.WHITE,
                Color.rgb(220, 255, 228),
                28,
                v -> sendUiAction(NativeBridge.UI_START_RUN, 0));
        playBtn.setTextSize(21f);
        playBtn.setShadowLayer(3f, 0f, 2f, Color.rgb(10, 96, 42));
        tapArea.addView(playBtn, new LinearLayout.LayoutParams(dp(248), dp(58)));

        root.addView(tapArea, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 0));

        // Bright sky-blue glossy bottom dock
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setPadding(dp(9), dp(9), dp(9), dp(9));
        dock.setBackground(glossyBg(
                Color.argb(242, 42, 144, 250),
                Color.argb(242, 20, 102, 212),
                Color.rgb(206, 240, 255), 2, 18));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeGlossyButton("SHOP", Color.rgb(255, 196, 36), Color.rgb(236, 146, 12),
                Color.rgb(42, 22, 4), Color.rgb(255, 246, 196), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SHOP)), navBtnLp(true));
        row1.addView(makeGlossyButton("RUNNERS", Color.rgb(164, 96, 252), Color.rgb(116, 54, 214),
                Color.WHITE, Color.rgb(234, 218, 255), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_CHARACTERS)), navBtnLp(true));
        row1.addView(makeGlossyButton("BOARDS", Color.rgb(34, 202, 238), Color.rgb(12, 152, 192),
                Color.WHITE, Color.rgb(214, 248, 255), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_BOARDS)), navBtnLp(false));
        dock.addView(row1, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 8));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(makeGlossyButton("MISSIONS", Color.rgb(66, 174, 255), Color.rgb(28, 122, 236),
                Color.WHITE, Color.rgb(214, 244, 255), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_MISSIONS)), navBtnLp(true));
        row2.addView(makeGlossyButton("CITIES", Color.rgb(252, 110, 154), Color.rgb(222, 62, 114),
                Color.WHITE, Color.rgb(255, 218, 232), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_CITIES)), navBtnLp(true));
        row2.addView(makeGlossyButton("SETTINGS", Color.rgb(88, 148, 226), Color.rgb(48, 102, 186),
                Color.WHITE, Color.rgb(214, 236, 255), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SETTINGS)), navBtnLp(false));
        dock.addView(row2, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 0));

        root.addView(dock, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));

        overlayRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private LinearLayout.LayoutParams navBtnLp(boolean rightGap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (rightGap) p.rightMargin = dp(8);
        return p;
    }

    private PowerBarRow createPowerBarRow(String title, int accentColor) {
        int maxBarPx = dp(116);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(5), dp(8), dp(6));
        box.setBackground(roundedBg(Color.argb(232, 22, 102, 214), accentColor, 2, 10));
        box.setVisibility(View.GONE);

        TextView lbl = makeText(title, 11f, Color.WHITE, true);
        box.addView(lbl, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 3));

        FrameLayout track = new FrameLayout(this);
        track.setBackground(roundedBg(Color.argb(165, 8, 42, 108), 0, 0, 4));
        View fill = new View(this);
        fill.setBackground(roundedBg(accentColor, 0, 0, 4));
        track.addView(fill, new FrameLayout.LayoutParams(maxBarPx, dp(7)));
        box.addView(track, new LinearLayout.LayoutParams(maxBarPx, dp(7)));

        return new PowerBarRow(box, lbl, fill, maxBarPx);
    }

    private void updatePowerBar(PowerBarRow row, String name, float rem, float maxSec) {
        if (row == null) return;
        if (rem > 0f) {
            row.container.setVisibility(View.VISIBLE);
            row.label.setText(String.format(Locale.US, "%s  %.1fs", name, rem));
            float frac = (maxSec > 0.01f) ? Math.max(0f, Math.min(1f, rem / maxSec)) : 0f;
            int w = Math.max(dp(6), Math.round(frac * row.maxBarPx));
            ViewGroup.LayoutParams lpFill = row.fillView.getLayoutParams();
            if (lpFill.width != w) {
                lpFill.width = w;
                row.fillView.setLayoutParams(lpFill);
            }
        } else {
            row.container.setVisibility(View.GONE);
        }
    }

    private void buildPlayingHud() {
        overlayRoot.removeAllViews();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(14), dp(12), dp(14));

        // Top HUD row: chunky sky-blue Pause || (left), optional Time Attack (center), 6-digit Score + yellow xN & Golden Coins pill (right)
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.TOP);

        Button pauseBtn = makeGlossyButton(
                "||",
                Color.rgb(58, 178, 255),
                Color.rgb(22, 128, 236),
                Color.WHITE,
                Color.rgb(224, 246, 255),
                13,
                v -> sendInput(NativeBridge.INPUT_PAUSE_TOGGLE));
        pauseBtn.setTextSize(16f);
        pauseBtn.setPadding(0, 0, 0, 0);
        top.addView(pauseBtn, new LinearLayout.LayoutParams(dp(50), dp(46)));

        hudTimerTxt = makeText("", 13.5f, Color.WHITE, true);
        hudTimerTxt.setGravity(Gravity.CENTER);
        hudTimerTxt.setPadding(dp(10), dp(6), dp(10), dp(6));
        hudTimerTxt.setBackground(glossyBg(Color.rgb(245, 72, 102), Color.rgb(206, 36, 68), Color.rgb(255, 224, 232), 2, 12));
        hudTimerTxt.setVisibility(View.GONE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(8);
        top.addView(hudTimerTxt, tLp);

        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // Exact Subway Surfers top-right cluster
        LinearLayout scoreCluster = new LinearLayout(this);
        scoreCluster.setOrientation(LinearLayout.VERTICAL);
        scoreCluster.setGravity(Gravity.END);

        LinearLayout scoreRow = new LinearLayout(this);
        scoreRow.setOrientation(LinearLayout.HORIZONTAL);
        scoreRow.setGravity(Gravity.CENTER_VERTICAL);

        hudScoreTxt = makeText("000000", 20f, Color.WHITE, true);
        hudScoreTxt.setPadding(dp(11), dp(5), dp(11), dp(5));
        hudScoreTxt.setBackground(glossyBg(
                Color.argb(242, 42, 142, 248),
                Color.argb(242, 18, 92, 206),
                Color.rgb(220, 246, 255), 2, 12));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.rightMargin = dp(6);
        scoreRow.addView(hudScoreTxt, scLp);

        hudMultTxt = makeText("x1", 15f, Color.rgb(36, 22, 4), true);
        hudMultTxt.setPadding(dp(9), dp(6), dp(9), dp(6));
        hudMultTxt.setBackground(glossyBg(
                Color.rgb(255, 234, 68),
                Color.rgb(255, 198, 18),
                Color.rgb(255, 250, 204), 2, 11));
        scoreRow.addView(hudMultTxt);

        scoreCluster.addView(scoreRow, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));

        hudCoinsTxt = makeText("COINS 0  •  0m", 12.5f, Color.rgb(44, 24, 4), true);
        hudCoinsTxt.setPadding(dp(11), dp(4), dp(11), dp(4));
        hudCoinsTxt.setBackground(glossyBg(
                Color.rgb(255, 216, 48),
                Color.rgb(245, 168, 12),
                Color.rgb(255, 246, 188), 2, 12));
        scoreCluster.addView(hudCoinsTxt);

        top.addView(scoreCluster, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(top, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        // Stumble warning badge
        hudStumbleTxt = makeText("GUARD CLOSE!", 12.5f, Color.WHITE, true);
        hudStumbleTxt.setGravity(Gravity.CENTER);
        hudStumbleTxt.setPadding(dp(12), dp(5), dp(12), dp(5));
        hudStumbleTxt.setBackground(glossyBg(Color.rgb(242, 58, 82), Color.rgb(206, 26, 52), Color.rgb(255, 224, 110), 2, 12));
        hudStumbleTxt.setVisibility(View.GONE);
        root.addView(hudStumbleTxt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        root.addView(new View(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 0));

        // Bottom HUD: Bottom-left active power-up duration bars + Headstart/ScoreBooster launch buttons; bottom-right Board
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.BOTTOM);

        LinearLayout leftStack = new LinearLayout(this);
        leftStack.setOrientation(LinearLayout.VERTICAL);
        leftStack.setGravity(Gravity.START);

        pwJetpack = createPowerBarRow("JETPACK", Color.rgb(255, 162, 32));
        pwSneakers = createPowerBarRow("SNEAKERS", Color.rgb(192, 108, 255));
        pwMagnet = createPowerBarRow("MAGNET", Color.rgb(255, 86, 96));
        pwDouble = createPowerBarRow("2X MULT", Color.rgb(255, 224, 42));
        pwBoard = createPowerBarRow("BOARD", Color.rgb(72, 224, 255));
        pwShield = createPowerBarRow("SHIELD", Color.rgb(56, 238, 146));
        pwPogo = createPowerBarRow("POGO", Color.rgb(255, 124, 198));

        leftStack.addView(pwJetpack.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwSneakers.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwMagnet.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwDouble.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwBoard.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwShield.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 5));
        leftStack.addView(pwPogo.container, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));

        LinearLayout boostRow = new LinearLayout(this);
        boostRow.setOrientation(LinearLayout.HORIZONTAL);

        hudHeadstartBtn = makeGlossyButton(
                "HEADSTART",
                Color.rgb(52, 204, 255),
                Color.rgb(12, 142, 240),
                Color.WHITE,
                Color.rgb(218, 248, 255),
                13,
                v -> sendInput(NativeBridge.INPUT_HEADSTART));
        hudHeadstartBtn.setTextSize(12.5f);
        hudHeadstartBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        b1.rightMargin = dp(8);
        boostRow.addView(hudHeadstartBtn, b1);

        hudBoosterBtn = makeGlossyButton(
                "+MULT",
                Color.rgb(174, 88, 252),
                Color.rgb(122, 42, 212),
                Color.rgb(255, 232, 82),
                Color.rgb(255, 214, 46),
                13,
                v -> sendInput(NativeBridge.INPUT_SCORE_BOOSTER));
        hudBoosterBtn.setTextSize(12.5f);
        hudBoosterBtn.setVisibility(View.GONE);
        boostRow.addView(hudBoosterBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));

        leftStack.addView(boostRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottom.addView(leftStack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        bottom.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        hudBoardBtn = makeGlossyButton(
                "BOARD",
                Color.rgb(56, 178, 255),
                Color.rgb(20, 124, 236),
                Color.WHITE,
                Color.rgb(216, 246, 255),
                13,
                v -> sendInput(NativeBridge.INPUT_HOVERBOARD));
        hudBoardBtn.setTextSize(12.5f);
        bottom.addView(hudBoardBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));

        root.addView(bottom, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));

        overlayRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void updatePlayingHud(NativeBridge.HudSnapshot h) {
        if (hudScoreTxt == null) return;
        hudScoreTxt.setText(String.format(Locale.US, "%06d", h.score));
        hudMultTxt.setText("x" + h.totalMultiplier);
        hudCoinsTxt.setText("COINS " + h.runCoins + "  •  " + h.distanceM + "m");

        if (h.mode == NativeBridge.MODE_TIME_ATTACK) {
            hudTimerTxt.setVisibility(View.VISIBLE);
            hudTimerTxt.setText(String.format(Locale.US, "TIME %.1fs", Math.max(0f, h.timeAttackLeft)));
        } else {
            hudTimerTxt.setVisibility(View.GONE);
        }

        if (h.stumbleT > 0f) {
            hudStumbleTxt.setVisibility(View.VISIBLE);
            hudStumbleTxt.setText(String.format(Locale.US, "GUARD CLOSE! (%.1fs)", h.stumbleT));
        } else {
            hudStumbleTxt.setVisibility(View.GONE);
        }

        updatePowerBar(pwJetpack, "JETPACK", h.jetpackT, h.jetpackMax);
        updatePowerBar(pwSneakers, "SNEAKERS", h.sneakersT, h.sneakersMax);
        updatePowerBar(pwMagnet, "MAGNET", h.magnetT, h.magnetMax);
        updatePowerBar(pwDouble, "2X MULT", h.doubleScoreT, h.doubleScoreMax);
        updatePowerBar(pwBoard, "BOARD", h.boardT, BOARD_DURATION_SEC);
        updatePowerBar(pwShield, "SHIELD", h.shieldT, SHIELD_DURATION_SEC);
        updatePowerBar(pwPogo, "POGO", h.pogoT, POGO_DURATION_SEC);

        boolean showHs = h.boosterOfferT > 0f && h.headstarts > 0 && h.headstartTierUsed < 3;
        hudHeadstartBtn.setVisibility(showHs ? View.VISIBLE : View.GONE);
        if (showHs) hudHeadstartBtn.setText("HEADSTART (" + h.headstarts + ")");

        boolean showSb = h.boosterOfferT > 0f && h.scoreBoosters > 0 && h.scoreBoosterTierUsed < 3;
        hudBoosterBtn.setVisibility(showSb ? View.VISIBLE : View.GONE);
        if (showSb) hudBoosterBtn.setText("+MULT (" + h.scoreBoosters + ")");

        if (h.boardT > 0f) {
            hudBoardBtn.setText("BOARD ON");
        } else if (h.boardCd > 0f) {
            hudBoardBtn.setText(String.format(Locale.US, "CD %.1fs", h.boardCd));
        } else {
            hudBoardBtn.setText("BOARD (" + h.hoverboards + ")");
        }
    }

    private void buildPausedOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(152, 14, 76, 168));
        LinearLayout card = makeCard(Color.argb(242, 28, 108, 212), Color.rgb(255, 224, 64));

        TextView ttl = makeText("PAUSED", 26f, Color.rgb(255, 232, 64), true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));
        TextView sub = makeText("MISSION SET " + h.missionSet + "  •  x" + h.totalMultiplier, 13f, Color.rgb(232, 246, 255), true);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));

        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 0), h.m0Prog, h.m0Goal, (h.missionDoneMask & 1) != 0, false, 0),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 1), h.m1Prog, h.m1Goal, (h.missionDoneMask & 2) != 0, false, 1),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 2), h.m2Prog, h.m2Goal, (h.missionDoneMask & 4) != 0, false, 2),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 14));

        card.addView(makeGlossyButton("RESUME", Color.rgb(46, 232, 118), Color.rgb(16, 178, 76),
                Color.WHITE, Color.rgb(220, 255, 228), 14,
                v -> sendUiAction(NativeBridge.UI_RESUME_RUN, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(50), 0f, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(makeGlossyButton("RESTART", Color.rgb(255, 196, 36), Color.rgb(236, 146, 12),
                Color.rgb(42, 22, 4), Color.rgb(255, 246, 196), 12,
                v -> sendUiAction(NativeBridge.UI_RESTART_RUN, 0)), navBtnLp(true));
        row.addView(makeGlossyButton("QUIT HOME", Color.rgb(246, 86, 108), Color.rgb(212, 44, 68),
                Color.WHITE, Color.rgb(255, 218, 226), 12,
                v -> sendUiAction(NativeBridge.UI_QUIT_HOME, 0)), navBtnLp(false));
        card.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildCountdownOverlay() {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(90, 14, 86, 186));
        countdownNumTxt = makeText("3", 68f, Color.rgb(255, 234, 64), true);
        countdownNumTxt.setGravity(Gravity.CENTER);
        countdownNumTxt.setPadding(dp(40), dp(20), dp(40), dp(20));
        countdownNumTxt.setBackground(glossyBg(
                Color.argb(242, 42, 134, 240),
                Color.argb(242, 22, 94, 198),
                Color.rgb(255, 224, 52), 4, 36));
        bg.addView(countdownNumTxt);
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildSaveMeOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(156, 14, 76, 168));
        LinearLayout card = makeCard(Color.argb(242, 28, 108, 212), Color.rgb(255, 224, 52));

        TextView ttl = makeText("SAVE ME?", 30f, Color.rgb(255, 232, 64), true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        saveMeTimerTxt = makeText(String.format(Locale.US, "TIME LEFT: %.1fs  •  KEYS: %d", h.saveMeT, h.keys),
                15f, Color.WHITE, true);
        saveMeTimerTxt.setGravity(Gravity.CENTER);
        card.addView(saveMeTimerTxt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 16));

        saveMeAcceptBtn = makeGlossyButton("SAVE ME (" + h.saveMeKeyCost + " KEYS)",
                Color.rgb(46, 232, 118), Color.rgb(16, 178, 76),
                Color.WHITE, Color.rgb(220, 255, 228), 14,
                v -> sendUiAction(NativeBridge.UI_SAVE_ME_ACCEPT, 0));
        card.addView(saveMeAcceptBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(54), 0f, 10));

        card.addView(makeGlossyButton("SKIP", Color.rgb(246, 86, 108), Color.rgb(212, 44, 68),
                Color.WHITE, Color.rgb(255, 218, 226), 12,
                v -> sendUiAction(NativeBridge.UI_SAVE_ME_DECLINE, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildGameOverOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(160, 14, 76, 168));
        LinearLayout card = makeCard(Color.argb(242, 28, 108, 212), Color.rgb(255, 224, 64));

        TextView ttl = makeText("RUN SUMMARY", 25f, Color.WHITE, true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));

        if (h.newHighScore != 0) {
            TextView badge = makeText("NEW HIGH SCORE!", 13.5f, Color.rgb(40, 22, 4), true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(12), dp(5), dp(12), dp(5));
            badge.setBackground(glossyBg(Color.rgb(255, 232, 64), Color.rgb(255, 194, 18), Color.rgb(255, 250, 204), 2, 10));
            card.addView(badge, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        }

        TextView sc = makeText(String.format(Locale.US, "%06d", h.score), 42f, Color.rgb(255, 232, 64), true);
        sc.setGravity(Gravity.CENTER);
        card.addView(sc, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 4));

        TextView stats = makeText("BEST: " + h.highScore + "  •  COINS: +" + h.runCoins + "  •  " + h.distanceM + "m",
                13.5f, Color.rgb(236, 248, 255), true);
        stats.setGravity(Gravity.CENTER);
        card.addView(stats, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));

        if (h.mysteryBoxesQueued > 0) {
            card.addView(makeGlossyButton("OPEN MYSTERY BOX (" + h.mysteryBoxesQueued + ")",
                    Color.rgb(255, 196, 36), Color.rgb(236, 146, 12),
                    Color.rgb(42, 22, 4), Color.rgb(255, 246, 196), 13,
                    v -> sendUiAction(NativeBridge.UI_OPEN_BOX, 0)),
                    lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 0f, 8));
        }
        if (h.lastBoxRewardKind != 0) {
            TextView rew = makeText("LAST BOX: " + rewardLabel(h.lastBoxRewardKind, h.lastBoxRewardAmt),
                    13.5f, Color.rgb(138, 255, 186), true);
            rew.setGravity(Gravity.CENTER);
            card.addView(rew, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 10));
        }

        card.addView(makeGlossyButton("PLAY AGAIN", Color.rgb(46, 232, 118), Color.rgb(16, 178, 76),
                Color.WHITE, Color.rgb(220, 255, 228), 14,
                v -> sendUiAction(NativeBridge.UI_RESTART_RUN, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(54), 0f, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(makeGlossyButton("SHOP", Color.rgb(66, 174, 255), Color.rgb(28, 122, 236),
                Color.WHITE, Color.rgb(214, 244, 255), 12,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SHOP)), navBtnLp(true));
        row.addView(makeGlossyButton("HOME", Color.rgb(164, 96, 252), Color.rgb(116, 54, 214),
                Color.WHITE, Color.rgb(234, 218, 255), 12,
                v -> sendUiAction(NativeBridge.UI_QUIT_HOME, 0)), navBtnLp(false));
        card.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildShopOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("SHOP & UPGRADES", h);
        body.addView(makeText("SINGLE-USE BOOSTS & BOXES", 13.5f, Color.rgb(255, 234, 64), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        body.addView(makeActionRow("Hoverboard", "Owned: " + h.hoverboards + " • 30s shield", "300c",
                Color.rgb(24, 206, 96), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 0)), rowLp());
        body.addView(makeActionRow("Headstart", "Owned: " + h.headstarts + " • Turbo flight", "2,000c",
                Color.rgb(24, 206, 96), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 1)), rowLp());
        body.addView(makeActionRow("Score Booster", "Owned: " + h.scoreBoosters + " • +Multiplier", "3,000c",
                Color.rgb(24, 206, 96), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 2)), rowLp());
        body.addView(makeActionRow("Mystery Box", "Queued: " + h.mysteryBoxesQueued + " • Random reward", "500c",
                Color.rgb(24, 206, 96), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 3)), rowLp());

        body.addView(makeText("POWER-UP UPGRADES (L0..L6)", 13.5f, Color.rgb(255, 234, 64), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        body.addView(makeActionRow("Jetpack  (L" + h.upgJetpack + "/6)", "Extend flight duration up to 25s",
                upgradeCost(h.upgJetpack), Color.rgb(42, 152, 252), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 0)), rowLp());
        body.addView(makeActionRow("Super Sneakers  (L" + h.upgSneakers + "/6)", "Extend high jump up to 30s",
                upgradeCost(h.upgSneakers), Color.rgb(42, 152, 252), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 1)), rowLp());
        body.addView(makeActionRow("Coin Magnet  (L" + h.upgMagnet + "/6)", "Extend coin pull up to 30s",
                upgradeCost(h.upgMagnet), Color.rgb(42, 152, 252), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 2)), rowLp());
        body.addView(makeActionRow("2x Multiplier  (L" + h.upgDouble + "/6)", "Extend 2x score up to 30s",
                upgradeCost(h.upgDouble), Color.rgb(42, 152, 252), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 3)), rowLp());
    }

    private void buildCharactersOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("RUNNERS (8)", h);
        for (int i = 0; i < RUNNER_NAMES.length; i++) {
            final int idx = i;
            boolean owned = ((h.ownedCharsMask >> i) & 1) != 0;
            boolean selected = h.selectedChar == i;
            String lbl = selected ? "EQUIPPED" : (owned ? "EQUIP" : "BUY");
            int col = selected ? Color.rgb(24, 206, 96) : (owned ? Color.rgb(42, 152, 252) : Color.rgb(248, 166, 18));
            body.addView(makeActionRow(RUNNER_NAMES[i], RUNNER_SUBS[i], lbl, col,
                    v -> sendUiAction(NativeBridge.UI_SELECT_OR_BUY_CHAR, idx)), rowLp());
        }
    }

    private void buildBoardsOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("HOVERBOARDS (8)", h);
        for (int i = 0; i < BOARD_NAMES.length; i++) {
            final int idx = i;
            boolean owned = ((h.ownedBoardsMask >> i) & 1) != 0;
            boolean selected = h.selectedBoard == i;
            String lbl = selected ? "EQUIPPED" : (owned ? "EQUIP" : "BUY");
            int col = selected ? Color.rgb(24, 206, 96) : (owned ? Color.rgb(42, 152, 252) : Color.rgb(248, 166, 18));
            body.addView(makeActionRow(BOARD_NAMES[i], BOARD_POWERS[i], lbl, col,
                    v -> sendUiAction(NativeBridge.UI_SELECT_OR_BUY_BOARD, idx)), rowLp());
        }
    }

    private void buildMissionsOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("MISSIONS & WORD HUNT", h);
        body.addView(makeText("MISSION SET " + h.missionSet + "  •  BASE MULTIPLIER x" + h.baseMultiplier,
                14f, Color.rgb(255, 234, 64), true), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 0), h.m0Prog, h.m0Goal, (h.missionDoneMask & 1) != 0, true, 0), rowLp());
        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 1), h.m1Prog, h.m1Goal, (h.missionDoneMask & 2) != 0, true, 1), rowLp());
        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 2), h.m2Prog, h.m2Goal, (h.missionDoneMask & 4) != 0, true, 2), rowLp());

        body.addView(makeText("DAILY WORD HUNT  •  STREAK: " + h.wordStreak,
                14f, Color.rgb(255, 234, 64), true), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        tiles.setGravity(Gravity.CENTER);
        String word = DAILY_WORDS[Math.floorMod(h.wordStreak, DAILY_WORDS.length)];
        int wlen = (h.wordLen > 0 && h.wordLen <= word.length()) ? h.wordLen : word.length();
        for (int i = 0; i < wlen; i++) {
            boolean got = ((h.wordMask >> i) & 1) != 0;
            TextView tile = makeText(String.valueOf(word.charAt(i)), 19f, got ? Color.rgb(40, 22, 4) : Color.rgb(214, 238, 255), true);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(got
                    ? glossyBg(Color.rgb(255, 232, 64), Color.rgb(250, 186, 16), Color.rgb(255, 250, 198), 2, 10)
                    : roundedBg(Color.argb(225, 20, 88, 186), Color.rgb(180, 226, 255), 2, 10));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(44), dp(48));
            tp.rightMargin = dp(6);
            tiles.addView(tile, tp);
        }
        body.addView(tiles, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));
    }

    private void buildCitiesOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("WORLD TOUR & MODES", h);
        body.addView(makeText("GAME MODES (4)", 13.5f, Color.rgb(255, 234, 64), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        for (int m = 0; m < MODE_NAMES.length; m++) {
            final int idx = m;
            boolean sel = h.mode == m;
            body.addView(makeActionRow(MODE_NAMES[m], sel ? "Selected Game Mode" : "Tap to activate",
                    sel ? "ACTIVE" : "SELECT", sel ? Color.rgb(24, 206, 96) : Color.rgb(42, 152, 252),
                    v -> sendUiAction(NativeBridge.UI_SELECT_MODE, idx)), rowLp());
        }

        body.addView(makeText("CITY THEMES (6)", 13.5f, Color.rgb(255, 234, 64), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        for (int c = 0; c < CITY_NAMES.length; c++) {
            final int idx = c;
            boolean sel = h.city == c;
            body.addView(makeActionRow(CITY_NAMES[c], CITY_SUBS[c],
                    sel ? "ACTIVE" : "SELECT", sel ? Color.rgb(24, 206, 96) : Color.rgb(42, 152, 252),
                    v -> sendUiAction(NativeBridge.UI_SELECT_CITY, idx)), rowLp());
        }
    }

    private void buildSettingsOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("SETTINGS & CONTROLS", h);
        boolean sfxOn = h.sfxEnabled != 0;
        boolean musOn = h.musicEnabled != 0;
        body.addView(makeActionRow("Sound Effects (SFX)", "Procedural whistle, chimes & effects",
                sfxOn ? "ON" : "OFF", sfxOn ? Color.rgb(24, 206, 96) : Color.rgb(232, 72, 92),
                v -> sendUiAction(NativeBridge.UI_TOGGLE_SFX, 0)), rowLp());
        body.addView(makeActionRow("Background Music", "Toggle music track",
                musOn ? "ON" : "OFF", musOn ? Color.rgb(24, 206, 96) : Color.rgb(232, 72, 92),
                v -> sendUiAction(NativeBridge.UI_TOGGLE_MUSIC, 0)), rowLp());

        LinearLayout guide = makeCard(Color.argb(240, 28, 108, 212), Color.rgb(196, 238, 255));
        guide.addView(makeText("TOUCH CONTROLS", 14.5f, Color.rgb(255, 234, 64), true));
        guide.addView(makeText("• Tap Anywhere on Home Track: Start Run Immediately\n"
                + "• Swipe Left / Right: Change Lanes\n"
                + "• Swipe Up: Jump (Air Double-Jump w/ Twin Wing)\n"
                + "• Swipe Down: Roll / Fast Dive in Air\n"
                + "• Double-Tap Anywhere: Activate Hoverboard\n"
                + "• Tap Booster Buttons at Run Start: Headstart / +Mult", 13f, Color.rgb(240, 250, 255), true));
        body.addView(guide, rowLp());
    }

    private LinearLayout startScrollScreen(String title, NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Color.argb(182, 14, 82, 178));
        outer.setPadding(dp(14), dp(16), dp(14), dp(16));

        outer.addView(makeModalHeader(title, h), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 10));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        sv.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(sv, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 0));

        overlayRoot.addView(outer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return body;
    }

    private LinearLayout makeCenteredModal(int bgColor) {
        LinearLayout bg = new LinearLayout(this);
        bg.setOrientation(LinearLayout.VERTICAL);
        bg.setGravity(Gravity.CENTER);
        bg.setBackgroundColor(bgColor);
        bg.setPadding(dp(22), dp(22), dp(22), dp(22));
        return bg;
    }

    private LinearLayout makeCard(int bgColor, int borderColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(glossyBg(brighten(bgColor, 1.12f), darken(bgColor, 0.88f), borderColor, 3, 20));
        return card;
    }

    private LinearLayout makeActionRow(String title, String sub, String btnLabel, int btnColor, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(glossyBg(
                Color.argb(242, 36, 124, 232),
                Color.argb(242, 22, 92, 198),
                Color.rgb(196, 236, 255), 2, 14));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(makeText(title, 14.5f, Color.WHITE, true));
        info.addView(makeText(sub, 11.5f, Color.rgb(220, 242, 255), false));
        row.addView(info, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));

        int fg = (Color.red(btnColor) > 220 && Color.green(btnColor) > 150) ? Color.rgb(40, 22, 4) : Color.WHITE;
        Button b = makeButton(btnLabel, btnColor, fg, listener);
        row.addView(b, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout makeMissionRow(String label, int prog, int goal, boolean done, boolean allowSkip, int slot) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(11), dp(9), dp(11), dp(9));
        row.setBackground(roundedBg(
                done ? Color.argb(140, 24, 196, 108) : Color.argb(215, 16, 80, 178),
                done ? Color.rgb(112, 255, 176) : Color.rgb(186, 232, 255), 2, 12));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(makeText(label, 13.5f, Color.WHITE, true));
        info.addView(makeText(done ? "COMPLETED!" : (prog + " / " + goal), 12f,
                done ? Color.rgb(154, 255, 198) : Color.rgb(255, 232, 64), true));
        row.addView(info, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));

        if (allowSkip && !done) {
            row.addView(makeGlossyButton("SKIP", Color.rgb(255, 168, 42), Color.rgb(232, 118, 14),
                    Color.WHITE, Color.rgb(255, 242, 196), 10,
                    v -> sendUiAction(NativeBridge.UI_SKIP_MISSION, slot)),
                    new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }

    private LinearLayout.LayoutParams rowLp() {
        return lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8);
    }

    private static String upgradeCost(int lvl) {
        if (lvl >= 6) return "MAX";
        switch (lvl) {
            case 0: return "500c";
            case 1: return "1,500c";
            case 2: return "3,000c";
            case 3: return "6,000c";
            case 4: return "12,000c";
            default: return "25,000c";
        }
    }

    private static String rewardLabel(int kind, int amt) {
        switch (kind) {
            case 1: return "+" + amt + " Coins";
            case 2: return "+" + amt + " Keys";
            case 3: return "+" + amt + " Hoverboards";
            case 4: return "+" + amt + " Headstarts";
            case 5: return "+" + amt + " Score Boosters";
            default: return "Reward x" + amt;
        }
    }
}
