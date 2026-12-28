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
 * Zero AndroidX dependencies: compiles directly against android-35/android.jar.
 */
public final class MainActivity extends Activity implements GameRenderer.HudListener {
    private static final String PREFS_NAME = "rail_rush_prefs";
    private static final String KEY_PROFILE = "save_profile_v1";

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
            "Frostlight Yard", "Starfall Junction", "Ember Foundry",
            "Overgrowth Line", "Cobalt Terminus", "Duskbell Crossing"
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
    private NativeBridge.HudSnapshot latestHud = null;

    // Live references for SCREEN_PLAYING / SCREEN_ENTER_RUN
    private TextView hudScoreTxt;
    private TextView hudCoinsTxt;
    private TextView hudTimerTxt;
    private TextView hudStumbleTxt;
    private TextView hudPowersTxt;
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
        root.setBackgroundColor(Color.rgb(14, 18, 32));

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
        int minDim = Math.min(v.getWidth(), v.getHeight());
        float threshold = Math.max(28f, minDim * 0.10f);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchStartX = ev.getX();
                touchStartY = ev.getY();
                swipeFired = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!swipeFired) {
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
                if (!swipeFired) {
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
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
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
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fgColor);
        b.setAllCaps(false);
        b.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        b.setTextSize(14f);
        b.setBackground(roundedBg(bgColor, Color.argb(50, 255, 255, 255), 10));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int marginBottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.bottomMargin = dp(marginBottomDp);
        return p;
    }

    private LinearLayout makeModalHeader(String title, NativeBridge.HudSnapshot h) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bar.setBackground(roundedBg(Color.argb(235, 12, 18, 34), Color.argb(40, 255, 255, 255), 12));

        Button back = makeButton("< HOME", Color.rgb(52, 65, 92), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_HOME));
        bar.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        mid.addView(makeText(title, 16f, Color.rgb(255, 214, 51), true));
        mid.addView(makeText("COINS " + h.totalCoins + "  •  KEYS " + h.keys + "  •  BOARDS " + h.hoverboards,
                11f, Color.rgb(210, 224, 248), false));
        bar.addView(mid, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));
        return bar;
    }

    private void buildHomeOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));

        // Top stats bar
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setPadding(dp(12), dp(8), dp(12), dp(8));
        stats.setBackground(roundedBg(Color.argb(210, 10, 16, 30), Color.argb(45, 255, 255, 255), 12));
        TextView stTxt = makeText(
                "BEST " + h.highScore + "   COINS " + h.totalCoins + "   KEYS " + h.keys + "   BOARDS " + h.hoverboards,
                12f, Color.rgb(255, 218, 72), true);
        stTxt.setGravity(Gravity.CENTER);
        stats.addView(stTxt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        root.addView(stats, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 16));

        // Hero title card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(dp(18), dp(16), dp(18), dp(16));
        hero.setBackground(roundedBg(Color.argb(195, 12, 18, 36), Color.rgb(255, 208, 46), 16));
        TextView title = makeText("RAIL RUSH", 34f, Color.rgb(255, 218, 56), true);
        title.setGravity(Gravity.CENTER);
        hero.addView(title);
        String cityStr = CITY_NAMES[Math.max(0, Math.min(CITY_NAMES.length - 1, h.city))];
        String modeStr = MODE_NAMES[Math.max(0, Math.min(MODE_NAMES.length - 1, h.mode))];
        hero.addView(makeText(cityStr + "  •  " + modeStr + "  •  x" + h.baseMultiplier,
                13f, Color.rgb(185, 224, 255), true));
        String rName = RUNNER_NAMES[Math.max(0, Math.min(RUNNER_NAMES.length - 1, h.selectedChar))];
        String bName = BOARD_NAMES[Math.max(0, Math.min(BOARD_NAMES.length - 1, h.selectedBoard))];
        hero.addView(makeText("Runner: " + rName + "  |  Board: " + bName,
                12f, Color.rgb(220, 232, 250), false));
        root.addView(hero, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));

        // Spacer so 3D rail-yard scene shines in the center
        root.addView(new View(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 0));

        // Play button + 6 navigation buttons
        Button playBtn = makeButton("PLAY", Color.rgb(16, 198, 118), Color.rgb(10, 24, 18),
                v -> sendUiAction(NativeBridge.UI_START_RUN, 0));
        playBtn.setTextSize(20f);
        root.addView(playBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), 0f, 10));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeButton("SHOP", Color.rgb(36, 82, 168), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SHOP)), navBtnLp(true));
        row1.addView(makeButton("RUNNERS", Color.rgb(98, 52, 162), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_CHARACTERS)), navBtnLp(true));
        row1.addView(makeButton("BOARDS", Color.rgb(24, 114, 136), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_BOARDS)), navBtnLp(false));
        root.addView(row1, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 8));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(makeButton("MISSIONS", Color.rgb(36, 82, 168), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_MISSIONS)), navBtnLp(true));
        row2.addView(makeButton("CITIES", Color.rgb(98, 52, 162), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_CITIES)), navBtnLp(true));
        row2.addView(makeButton("SETTINGS", Color.rgb(52, 66, 94), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SETTINGS)), navBtnLp(false));
        root.addView(row2, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 0));

        overlayRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private LinearLayout.LayoutParams navBtnLp(boolean rightGap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (rightGap) p.rightMargin = dp(8);
        return p;
    }

    private void buildPlayingHud() {
        overlayRoot.removeAllViews();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(14), dp(12), dp(14));

        // Top HUD row
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.TOP);

        Button pauseBtn = makeButton("II", Color.argb(220, 18, 28, 52), Color.WHITE,
                v -> sendInput(NativeBridge.INPUT_PAUSE_TOGGLE));
        top.addView(pauseBtn, new LinearLayout.LayoutParams(dp(48), dp(42)));

        hudTimerTxt = makeText("", 14f, Color.rgb(255, 110, 120), true);
        hudTimerTxt.setGravity(Gravity.CENTER);
        hudTimerTxt.setPadding(dp(10), dp(6), dp(10), dp(6));
        hudTimerTxt.setBackground(roundedBg(Color.argb(190, 10, 16, 30), Color.argb(40, 255, 255, 255), 10));
        hudTimerTxt.setVisibility(View.GONE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(8);
        tLp.rightMargin = dp(8);
        top.addView(hudTimerTxt, tLp);

        View topSpacer = new View(this);
        top.addView(topSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout scoreBox = new LinearLayout(this);
        scoreBox.setOrientation(LinearLayout.VERTICAL);
        scoreBox.setGravity(Gravity.END);
        scoreBox.setPadding(dp(10), dp(6), dp(10), dp(6));
        scoreBox.setBackground(roundedBg(Color.argb(195, 10, 16, 30), Color.argb(45, 255, 255, 255), 10));
        hudScoreTxt = makeText("x1  0", 19f, Color.WHITE, true);
        hudCoinsTxt = makeText("COINS 0  •  0m", 12f, Color.rgb(255, 220, 68), true);
        scoreBox.addView(hudScoreTxt);
        scoreBox.addView(hudCoinsTxt);
        top.addView(scoreBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(top, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        // Stumble warning badge
        hudStumbleTxt = makeText("CHASER CLOSE!", 12f, Color.WHITE, true);
        hudStumbleTxt.setGravity(Gravity.CENTER);
        hudStumbleTxt.setPadding(dp(10), dp(4), dp(10), dp(4));
        hudStumbleTxt.setBackground(roundedBg(Color.argb(225, 220, 38, 60), 0, 8));
        hudStumbleTxt.setVisibility(View.GONE);
        root.addView(hudStumbleTxt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        // Left-side active power timers
        hudPowersTxt = makeText("", 12f, Color.rgb(240, 248, 255), true);
        hudPowersTxt.setPadding(dp(10), dp(6), dp(10), dp(6));
        hudPowersTxt.setBackground(roundedBg(Color.argb(195, 12, 18, 34), Color.rgb(56, 189, 248), 10));
        hudPowersTxt.setVisibility(View.GONE);
        root.addView(hudPowersTxt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(new View(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f, 0));

        // Bottom early-run boosts + hoverboard button
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);

        hudHeadstartBtn = makeButton("HEADSTART", Color.rgb(236, 134, 24), Color.rgb(24, 14, 4),
                v -> sendInput(NativeBridge.INPUT_HEADSTART));
        hudHeadstartBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        b1.rightMargin = dp(8);
        bottom.addView(hudHeadstartBtn, b1);

        hudBoosterBtn = makeButton("+MULT", Color.rgb(236, 134, 24), Color.rgb(24, 14, 4),
                v -> sendInput(NativeBridge.INPUT_SCORE_BOOSTER));
        hudBoosterBtn.setVisibility(View.GONE);
        bottom.addView(hudBoosterBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        bottom.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        hudBoardBtn = makeButton("BOARD", Color.argb(225, 28, 126, 224), Color.WHITE,
                v -> sendInput(NativeBridge.INPUT_HOVERBOARD));
        bottom.addView(hudBoardBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        root.addView(bottom, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));

        overlayRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void updatePlayingHud(NativeBridge.HudSnapshot h) {
        if (hudScoreTxt == null) return;
        hudScoreTxt.setText("x" + h.totalMultiplier + "  " + h.score);
        hudCoinsTxt.setText("COINS " + h.runCoins + "  •  " + h.distanceM + "m");

        if (h.mode == NativeBridge.MODE_TIME_ATTACK) {
            hudTimerTxt.setVisibility(View.VISIBLE);
            hudTimerTxt.setText(String.format(Locale.US, "TIME %.1fs", Math.max(0f, h.timeAttackLeft)));
        } else {
            hudTimerTxt.setVisibility(View.GONE);
        }

        if (h.stumbleT > 0f) {
            hudStumbleTxt.setVisibility(View.VISIBLE);
            hudStumbleTxt.setText(String.format(Locale.US, "CHASER CLOSE! (%.1fs)", h.stumbleT));
        } else {
            hudStumbleTxt.setVisibility(View.GONE);
        }

        StringBuilder pw = new StringBuilder();
        if (h.jetpackT > 0f) pw.append(String.format(Locale.US, "JETPACK %.1fs\n", h.jetpackT));
        if (h.sneakersT > 0f) pw.append(String.format(Locale.US, "SNEAKERS %.1fs\n", h.sneakersT));
        if (h.magnetT > 0f) pw.append(String.format(Locale.US, "MAGNET %.1fs\n", h.magnetT));
        if (h.doubleScoreT > 0f) pw.append(String.format(Locale.US, "2X MULT %.1fs\n", h.doubleScoreT));
        if (h.boardT > 0f) pw.append(String.format(Locale.US, "BOARD %.1fs\n", h.boardT));
        if (h.shieldT > 0f) pw.append(String.format(Locale.US, "SHIELD %.1fs\n", h.shieldT));
        if (h.pogoT > 0f) pw.append(String.format(Locale.US, "POGO %.1fs\n", h.pogoT));
        if (pw.length() > 0) {
            pw.setLength(pw.length() - 1);
            hudPowersTxt.setText(pw.toString());
            hudPowersTxt.setVisibility(View.VISIBLE);
        } else {
            hudPowersTxt.setVisibility(View.GONE);
        }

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
        LinearLayout bg = makeCenteredModal(Color.argb(195, 6, 10, 20));
        LinearLayout card = makeCard(Color.argb(245, 16, 24, 44), Color.argb(60, 255, 255, 255));

        TextView ttl = makeText("PAUSED", 24f, Color.rgb(255, 214, 51), true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));
        TextView sub = makeText("MISSION SET " + h.missionSet + "  •  x" + h.totalMultiplier, 13f, Color.rgb(185, 208, 240), true);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));

        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 0), h.m0Prog, h.m0Goal, (h.missionDoneMask & 1) != 0, false, 0),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 1), h.m1Prog, h.m1Goal, (h.missionDoneMask & 2) != 0, false, 1),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        card.addView(makeMissionRow(missionSlotLabel(h.missionSet, 2), h.m2Prog, h.m2Goal, (h.missionDoneMask & 4) != 0, false, 2),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 14));

        card.addView(makeButton("RESUME", Color.rgb(16, 198, 118), Color.rgb(10, 24, 18),
                v -> sendUiAction(NativeBridge.UI_RESUME_RUN, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 0f, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(makeButton("RESTART", Color.rgb(48, 102, 206), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_RESTART_RUN, 0)), navBtnLp(true));
        row.addView(makeButton("QUIT HOME", Color.rgb(180, 48, 68), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_QUIT_HOME, 0)), navBtnLp(false));
        card.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildCountdownOverlay() {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(120, 6, 10, 20));
        countdownNumTxt = makeText("3", 64f, Color.rgb(255, 224, 72), true);
        countdownNumTxt.setGravity(Gravity.CENTER);
        countdownNumTxt.setPadding(dp(36), dp(18), dp(36), dp(18));
        countdownNumTxt.setBackground(roundedBg(Color.argb(230, 14, 22, 42), Color.rgb(255, 214, 51), 32));
        bg.addView(countdownNumTxt);
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildSaveMeOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(200, 18, 6, 14));
        LinearLayout card = makeCard(Color.argb(245, 22, 18, 40), Color.rgb(255, 86, 118));

        TextView ttl = makeText("SAVE ME?", 28f, Color.rgb(255, 220, 70), true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        saveMeTimerTxt = makeText(String.format(Locale.US, "TIME LEFT: %.1fs  •  KEYS: %d", h.saveMeT, h.keys),
                15f, Color.WHITE, true);
        saveMeTimerTxt.setGravity(Gravity.CENTER);
        card.addView(saveMeTimerTxt, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 16));

        saveMeAcceptBtn = makeButton("SAVE ME (" + h.saveMeKeyCost + " KEYS)", Color.rgb(16, 198, 118), Color.rgb(10, 24, 18),
                v -> sendUiAction(NativeBridge.UI_SAVE_ME_ACCEPT, 0));
        card.addView(saveMeAcceptBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 0f, 10));

        card.addView(makeButton("SKIP", Color.rgb(64, 72, 92), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_SAVE_ME_DECLINE, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildGameOverOverlay(NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout bg = makeCenteredModal(Color.argb(210, 8, 12, 24));
        LinearLayout card = makeCard(Color.argb(245, 16, 24, 44), Color.rgb(76, 130, 246));

        TextView ttl = makeText("RUN SUMMARY", 24f, Color.WHITE, true);
        ttl.setGravity(Gravity.CENTER);
        card.addView(ttl, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 6));

        if (h.newHighScore != 0) {
            TextView badge = makeText("NEW HIGH SCORE!", 13f, Color.rgb(26, 18, 4), true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(12), dp(4), dp(12), dp(4));
            badge.setBackground(roundedBg(Color.rgb(255, 200, 32), 0, 8));
            card.addView(badge, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        }

        TextView sc = makeText(String.valueOf(h.score), 40f, Color.rgb(255, 224, 72), true);
        sc.setGravity(Gravity.CENTER);
        card.addView(sc, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 4));

        TextView stats = makeText("BEST: " + h.highScore + "  •  COINS: +" + h.runCoins + "  •  " + h.distanceM + "m",
                13f, Color.rgb(200, 218, 244), true);
        stats.setGravity(Gravity.CENTER);
        card.addView(stats, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));

        if (h.mysteryBoxesQueued > 0) {
            card.addView(makeButton("OPEN MYSTERY BOX (" + h.mysteryBoxesQueued + ")", Color.rgb(236, 146, 24), Color.rgb(24, 14, 4),
                    v -> sendUiAction(NativeBridge.UI_OPEN_BOX, 0)),
                    lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(46), 0f, 8));
        }
        if (h.lastBoxRewardKind != 0) {
            TextView rew = makeText("LAST BOX: " + rewardLabel(h.lastBoxRewardKind, h.lastBoxRewardAmt),
                    13f, Color.rgb(100, 245, 175), true);
            rew.setGravity(Gravity.CENTER);
            card.addView(rew, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 10));
        }

        card.addView(makeButton("PLAY AGAIN", Color.rgb(16, 198, 118), Color.rgb(10, 24, 18),
                v -> sendUiAction(NativeBridge.UI_RESTART_RUN, 0)),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 0f, 8));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(makeButton("SHOP", Color.rgb(48, 102, 206), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_OPEN_SCREEN, NativeBridge.SCREEN_SHOP)), navBtnLp(true));
        row.addView(makeButton("HOME", Color.rgb(56, 68, 96), Color.WHITE,
                v -> sendUiAction(NativeBridge.UI_QUIT_HOME, 0)), navBtnLp(false));
        card.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), 0f, 0));

        bg.addView(card, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0));
        overlayRoot.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildShopOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("SHOP & UPGRADES", h);
        body.addView(makeText("SINGLE-USE BOOSTS & BOXES", 13f, Color.rgb(255, 214, 51), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        body.addView(makeActionRow("Hoverboard", "Owned: " + h.hoverboards + " • 30s shield", "300c",
                Color.rgb(22, 166, 104), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 0)), rowLp());
        body.addView(makeActionRow("Headstart", "Owned: " + h.headstarts + " • Turbo flight", "2,000c",
                Color.rgb(22, 166, 104), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 1)), rowLp());
        body.addView(makeActionRow("Score Booster", "Owned: " + h.scoreBoosters + " • +Multiplier", "3,000c",
                Color.rgb(22, 166, 104), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 2)), rowLp());
        body.addView(makeActionRow("Mystery Box", "Queued: " + h.mysteryBoxesQueued + " • Random reward", "500c",
                Color.rgb(22, 166, 104), v -> sendUiAction(NativeBridge.UI_BUY_CONSUMABLE, 3)), rowLp());

        body.addView(makeText("POWER-UP UPGRADES (L0..L6)", 13f, Color.rgb(255, 214, 51), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        body.addView(makeActionRow("Jetpack  (L" + h.upgJetpack + "/6)", "Extend flight duration up to 25s",
                upgradeCost(h.upgJetpack), Color.rgb(48, 102, 206), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 0)), rowLp());
        body.addView(makeActionRow("Super Sneakers  (L" + h.upgSneakers + "/6)", "Extend high jump up to 30s",
                upgradeCost(h.upgSneakers), Color.rgb(48, 102, 206), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 1)), rowLp());
        body.addView(makeActionRow("Coin Magnet  (L" + h.upgMagnet + "/6)", "Extend coin pull up to 30s",
                upgradeCost(h.upgMagnet), Color.rgb(48, 102, 206), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 2)), rowLp());
        body.addView(makeActionRow("2x Multiplier  (L" + h.upgDouble + "/6)", "Extend 2x score up to 30s",
                upgradeCost(h.upgDouble), Color.rgb(48, 102, 206), v -> sendUiAction(NativeBridge.UI_BUY_UPGRADE, 3)), rowLp());
    }

    private void buildCharactersOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("RUNNERS (8)", h);
        for (int i = 0; i < RUNNER_NAMES.length; i++) {
            final int idx = i;
            boolean owned = ((h.ownedCharsMask >> i) & 1) != 0;
            boolean selected = h.selectedChar == i;
            String lbl = selected ? "EQUIPPED" : (owned ? "EQUIP" : "BUY");
            int col = selected ? Color.rgb(16, 185, 129) : (owned ? Color.rgb(48, 102, 206) : Color.rgb(218, 134, 24));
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
            int col = selected ? Color.rgb(16, 185, 129) : (owned ? Color.rgb(48, 102, 206) : Color.rgb(218, 134, 24));
            body.addView(makeActionRow(BOARD_NAMES[i], BOARD_POWERS[i], lbl, col,
                    v -> sendUiAction(NativeBridge.UI_SELECT_OR_BUY_BOARD, idx)), rowLp());
        }
    }

    private void buildMissionsOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("MISSIONS & WORD HUNT", h);
        body.addView(makeText("MISSION SET " + h.missionSet + "  •  BASE MULTIPLIER x" + h.baseMultiplier,
                14f, Color.rgb(255, 214, 51), true), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 0), h.m0Prog, h.m0Goal, (h.missionDoneMask & 1) != 0, true, 0), rowLp());
        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 1), h.m1Prog, h.m1Goal, (h.missionDoneMask & 2) != 0, true, 1), rowLp());
        body.addView(makeMissionRow(missionSlotLabel(h.missionSet, 2), h.m2Prog, h.m2Goal, (h.missionDoneMask & 4) != 0, true, 2), rowLp());

        body.addView(makeText("DAILY WORD HUNT  •  STREAK: " + h.wordStreak,
                14f, Color.rgb(255, 214, 51), true), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));

        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        tiles.setGravity(Gravity.CENTER);
        String word = DAILY_WORDS[Math.floorMod(h.wordStreak, DAILY_WORDS.length)];
        int wlen = (h.wordLen > 0 && h.wordLen <= word.length()) ? h.wordLen : word.length();
        for (int i = 0; i < wlen; i++) {
            boolean got = ((h.wordMask >> i) & 1) != 0;
            TextView tile = makeText(String.valueOf(word.charAt(i)), 18f, got ? Color.rgb(24, 16, 4) : Color.rgb(160, 178, 208), true);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(roundedBg(got ? Color.rgb(255, 200, 36) : Color.argb(35, 255, 255, 255),
                    got ? Color.rgb(255, 240, 150) : Color.argb(50, 255, 255, 255), 8));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(44), dp(48));
            tp.rightMargin = dp(6);
            tiles.addView(tile, tp);
        }
        body.addView(tiles, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 12));
    }

    private void buildCitiesOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("WORLD TOUR & MODES", h);
        body.addView(makeText("GAME MODES (4)", 13f, Color.rgb(255, 214, 51), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        for (int m = 0; m < MODE_NAMES.length; m++) {
            final int idx = m;
            boolean sel = h.mode == m;
            body.addView(makeActionRow(MODE_NAMES[m], sel ? "Selected Game Mode" : "Tap to activate",
                    sel ? "ACTIVE" : "SELECT", sel ? Color.rgb(16, 185, 129) : Color.rgb(48, 102, 206),
                    v -> sendUiAction(NativeBridge.UI_SELECT_MODE, idx)), rowLp());
        }

        body.addView(makeText("CITY THEMES (6)", 13f, Color.rgb(255, 214, 51), true),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 8));
        for (int c = 0; c < CITY_NAMES.length; c++) {
            final int idx = c;
            boolean sel = h.city == c;
            body.addView(makeActionRow(CITY_NAMES[c], sel ? "Active City Theme" : "Tap to travel",
                    sel ? "ACTIVE" : "SELECT", sel ? Color.rgb(16, 185, 129) : Color.rgb(48, 102, 206),
                    v -> sendUiAction(NativeBridge.UI_SELECT_CITY, idx)), rowLp());
        }
    }

    private void buildSettingsOverlay(NativeBridge.HudSnapshot h) {
        LinearLayout body = startScrollScreen("SETTINGS & CONTROLS", h);
        boolean sfxOn = h.sfxEnabled != 0;
        boolean musOn = h.musicEnabled != 0;
        body.addView(makeActionRow("Sound Effects (SFX)", "Procedural audio cues",
                sfxOn ? "ON" : "OFF", sfxOn ? Color.rgb(16, 185, 129) : Color.rgb(76, 86, 108),
                v -> sendUiAction(NativeBridge.UI_TOGGLE_SFX, 0)), rowLp());
        body.addView(makeActionRow("Background Music", "Toggle music track",
                musOn ? "ON" : "OFF", musOn ? Color.rgb(16, 185, 129) : Color.rgb(76, 86, 108),
                v -> sendUiAction(NativeBridge.UI_TOGGLE_MUSIC, 0)), rowLp());

        LinearLayout guide = makeCard(Color.argb(220, 18, 28, 52), Color.argb(40, 255, 255, 255));
        guide.addView(makeText("TOUCH CONTROLS", 14f, Color.rgb(255, 214, 51), true));
        guide.addView(makeText("• Swipe Left / Right: Change Lanes\n"
                + "• Swipe Up: Jump (Air Double-Jump w/ Twin Wing)\n"
                + "• Swipe Down: Roll / Fast Dive in Air\n"
                + "• Double-Tap Anywhere: Activate Hoverboard\n"
                + "• Tap Booster Buttons at Run Start: Headstart / +Mult", 13f, Color.rgb(226, 236, 252), false));
        body.addView(guide, rowLp());
    }

    private LinearLayout startScrollScreen(String title, NativeBridge.HudSnapshot h) {
        overlayRoot.removeAllViews();
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(Color.argb(220, 8, 12, 24));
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
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(roundedBg(bgColor, borderColor, 16));
        return card;
    }

    private LinearLayout makeActionRow(String title, String sub, String btnLabel, int btnColor, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(roundedBg(Color.argb(230, 18, 28, 52), Color.argb(40, 255, 255, 255), 12));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(makeText(title, 14f, Color.WHITE, true));
        info.addView(makeText(sub, 11f, Color.rgb(176, 200, 232), false));
        row.addView(info, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));

        Button b = makeButton(btnLabel, btnColor, Color.WHITE, listener);
        row.addView(b, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout makeMissionRow(String label, int prog, int goal, boolean done, boolean allowSkip, int slot) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(roundedBg(
                done ? Color.argb(90, 16, 180, 110) : Color.argb(30, 255, 255, 255),
                done ? Color.rgb(34, 211, 140) : Color.argb(45, 255, 255, 255), 10));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(makeText(label, 13f, Color.WHITE, true));
        info.addView(makeText(done ? "COMPLETED" : (prog + " / " + goal), 12f,
                done ? Color.rgb(110, 255, 180) : Color.rgb(255, 215, 80), true));
        row.addView(info, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0));

        if (allowSkip && !done) {
            row.addView(makeButton("SKIP", Color.rgb(210, 110, 40), Color.WHITE,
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
