package com.railrush.app;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * JNI wrapper for libsubway_android.so (Blood core) + libsubway_jni.so (C bridge).
 * All byte layouts match build/web/subway_wasm.h and build/android/native/subway_android.h.
 */
public final class NativeBridge {
    static {
        System.loadLibrary("subway_android");
        System.loadLibrary("subway_jni");
    }

    // Verified C-ABI struct sizes
    public static final int RENDER_TRI_BYTES = 40;
    public static final int AUDIO_CUE_BYTES = 16;
    public static final int HUD_STATE_BYTES = 252;
    public static final int SAVE_PROFILE_BYTES = 104;

    // Screen IDs
    public static final int SCREEN_HOME = 0;
    public static final int SCREEN_ENTER_RUN = 1;
    public static final int SCREEN_PLAYING = 2;
    public static final int SCREEN_PAUSED = 3;
    public static final int SCREEN_RESUME_COUNTDOWN = 4;
    public static final int SCREEN_SAVE_ME = 5;
    public static final int SCREEN_GAME_OVER = 6;
    public static final int SCREEN_SHOP = 7;
    public static final int SCREEN_CHARACTERS = 8;
    public static final int SCREEN_BOARDS = 9;
    public static final int SCREEN_MISSIONS = 10;
    public static final int SCREEN_CITIES = 11;
    public static final int SCREEN_SETTINGS = 12;

    // Game Modes
    public static final int MODE_CLASSIC = 0;
    public static final int MODE_TIME_ATTACK = 1;
    public static final int MODE_FLOOR_IS_LAVA = 2;
    public static final int MODE_MYSTERY_HURDLES = 3;

    // Gameplay Inputs
    public static final int INPUT_NONE = 0;
    public static final int INPUT_LEFT = 1;
    public static final int INPUT_RIGHT = 2;
    public static final int INPUT_UP = 3;
    public static final int INPUT_DOWN = 4;
    public static final int INPUT_HOVERBOARD = 5;
    public static final int INPUT_PAUSE_TOGGLE = 6;
    public static final int INPUT_HEADSTART = 7;
    public static final int INPUT_SCORE_BOOSTER = 8;

    // UI Actions
    public static final int UI_START_RUN = 1;
    public static final int UI_RESUME_RUN = 2;
    public static final int UI_QUIT_HOME = 3;
    public static final int UI_OPEN_SCREEN = 4;
    public static final int UI_SAVE_ME_ACCEPT = 5;
    public static final int UI_SAVE_ME_DECLINE = 6;
    public static final int UI_BUY_CONSUMABLE = 7;
    public static final int UI_BUY_UPGRADE = 8;
    public static final int UI_SELECT_OR_BUY_CHAR = 9;
    public static final int UI_SELECT_OR_BUY_BOARD = 10;
    public static final int UI_SELECT_CITY = 11;
    public static final int UI_SELECT_MODE = 12;
    public static final int UI_SKIP_MISSION = 13;
    public static final int UI_OPEN_BOX = 14;
    public static final int UI_TOGGLE_SFX = 15;
    public static final int UI_TOGGLE_MUSIC = 16;
    public static final int UI_RESTART_RUN = 17;

    // Audio Cue IDs
    public static final int SFX_SWIPE = 1;
    public static final int SFX_JUMP = 2;
    public static final int SFX_SUPER_JUMP = 3;
    public static final int SFX_LAND = 4;
    public static final int SFX_ROLL = 5;
    public static final int SFX_COIN = 6;
    public static final int SFX_POWER_UP = 7;
    public static final int SFX_POWER_DOWN = 8;
    public static final int SFX_BOARD_ON = 9;
    public static final int SFX_BOARD_BREAK = 10;
    public static final int SFX_STUMBLE = 11;
    public static final int SFX_CRASH = 12;
    public static final int SFX_REVIVE = 13;
    public static final int SFX_HEADSTART = 14;
    public static final int SFX_SCORE_BOOSTER = 15;
    public static final int SFX_TRAIN_PASS = 16;
    public static final int SFX_MISSION_DONE = 17;
    public static final int SFX_MYSTERY_BOX = 18;
    public static final int SFX_HIGH_SCORE = 19;
    public static final int SFX_UI_TAP = 20;
    public static final int SFX_WORD_LETTER = 21;

    private NativeBridge() {}

    public static native long nativeCreate();
    public static native int nativeDestroy(long handle);
    public static native int nativeSetViewport(long handle, float w, float h);
    public static native int nativeStep(long handle, float dt);
    public static native int nativeInput(long handle, int action);
    public static native int nativeUiAction(long handle, int op, int arg);
    public static native int nativeCopyTris(long handle, ByteBuffer directBuf, int maxTris);
    public static native int nativeCopyAudio(long handle, ByteBuffer directBuf, int maxCues);
    public static native int nativeHud(long handle, ByteBuffer directBuf);
    public static native int nativeSaveState(long handle, ByteBuffer directBuf);
    public static native int nativeLoadState(long handle, ByteBuffer directBuf);
    public static native long nativeSimHash(long handle);

    /**
     * Exact 252-byte little-endian reader for subway_core_HudState.
     */
    public static final class HudSnapshot {
        public int screen;
        public int mode;
        public int city;
        public int score;
        public int highScore;
        public int runCoins;
        public int totalCoins;
        public int keys;
        public int hoverboards;
        public int headstarts;
        public int scoreBoosters;
        public int mysteryBoxesQueued;
        public int totalMultiplier;
        public int baseMultiplier;
        public float speed;
        public int distanceM;
        public int lane;
        public int triCount;
        public int audioCount;
        public float countdownT;
        public float saveMeT;
        public int saveMeKeyCost;
        public float boosterOfferT;
        public float timeAttackLeft;
        public float jetpackT;
        public float jetpackMax;
        public float sneakersT;
        public float sneakersMax;
        public float magnetT;
        public float magnetMax;
        public float doubleScoreT;
        public float doubleScoreMax;
        public float boardT;
        public float boardCd;
        public float shieldT;
        public float pogoT;
        public float stumbleT;
        public int selectedChar;
        public int selectedBoard;
        public int ownedCharsMask;
        public int ownedBoardsMask;
        public int headstartTierUsed;
        public int scoreBoosterTierUsed;
        public int missionSet;
        public int missionDoneMask;
        public int m0Prog;
        public int m0Goal;
        public int m1Prog;
        public int m1Goal;
        public int m2Prog;
        public int m2Goal;
        public int wordMask;
        public int wordLen;
        public int wordStreak;
        public int upgJetpack;
        public int upgSneakers;
        public int upgMagnet;
        public int upgDouble;
        public int newHighScore;
        public int sfxEnabled;
        public int musicEnabled;
        public int lastBoxRewardKind;
        public int lastBoxRewardAmt;

        public void readFrom(ByteBuffer buf) {
            buf.order(ByteOrder.LITTLE_ENDIAN);
            screen = buf.getInt(0);
            mode = buf.getInt(4);
            city = buf.getInt(8);
            score = buf.getInt(12);
            highScore = buf.getInt(16);
            runCoins = buf.getInt(20);
            totalCoins = buf.getInt(24);
            keys = buf.getInt(28);
            hoverboards = buf.getInt(32);
            headstarts = buf.getInt(36);
            scoreBoosters = buf.getInt(40);
            mysteryBoxesQueued = buf.getInt(44);
            totalMultiplier = buf.getInt(48);
            baseMultiplier = buf.getInt(52);
            speed = buf.getFloat(56);
            distanceM = buf.getInt(60);
            lane = buf.getInt(64);
            triCount = buf.getInt(68);
            audioCount = buf.getInt(72);
            countdownT = buf.getFloat(76);
            saveMeT = buf.getFloat(80);
            saveMeKeyCost = buf.getInt(84);
            boosterOfferT = buf.getFloat(88);
            timeAttackLeft = buf.getFloat(92);
            jetpackT = buf.getFloat(96);
            jetpackMax = buf.getFloat(100);
            sneakersT = buf.getFloat(104);
            sneakersMax = buf.getFloat(108);
            magnetT = buf.getFloat(112);
            magnetMax = buf.getFloat(116);
            doubleScoreT = buf.getFloat(120);
            doubleScoreMax = buf.getFloat(124);
            boardT = buf.getFloat(128);
            boardCd = buf.getFloat(132);
            shieldT = buf.getFloat(136);
            pogoT = buf.getFloat(140);
            stumbleT = buf.getFloat(144);
            selectedChar = buf.getInt(148);
            selectedBoard = buf.getInt(152);
            ownedCharsMask = buf.getInt(156);
            ownedBoardsMask = buf.getInt(160);
            headstartTierUsed = buf.getInt(164);
            scoreBoosterTierUsed = buf.getInt(168);
            missionSet = buf.getInt(172);
            missionDoneMask = buf.getInt(176);
            m0Prog = buf.getInt(180);
            m0Goal = buf.getInt(184);
            m1Prog = buf.getInt(188);
            m1Goal = buf.getInt(192);
            m2Prog = buf.getInt(196);
            m2Goal = buf.getInt(200);
            wordMask = buf.getInt(204);
            wordLen = buf.getInt(208);
            wordStreak = buf.getInt(212);
            upgJetpack = buf.getInt(216);
            upgSneakers = buf.getInt(220);
            upgMagnet = buf.getInt(224);
            upgDouble = buf.getInt(228);
            newHighScore = buf.getInt(232);
            sfxEnabled = buf.getInt(236);
            musicEnabled = buf.getInt(240);
            lastBoxRewardKind = buf.getInt(244);
            lastBoxRewardAmt = buf.getInt(248);
        }

        public HudSnapshot copy() {
            HudSnapshot c = new HudSnapshot();
            c.screen = screen;
            c.mode = mode;
            c.city = city;
            c.score = score;
            c.highScore = highScore;
            c.runCoins = runCoins;
            c.totalCoins = totalCoins;
            c.keys = keys;
            c.hoverboards = hoverboards;
            c.headstarts = headstarts;
            c.scoreBoosters = scoreBoosters;
            c.mysteryBoxesQueued = mysteryBoxesQueued;
            c.totalMultiplier = totalMultiplier;
            c.baseMultiplier = baseMultiplier;
            c.speed = speed;
            c.distanceM = distanceM;
            c.lane = lane;
            c.triCount = triCount;
            c.audioCount = audioCount;
            c.countdownT = countdownT;
            c.saveMeT = saveMeT;
            c.saveMeKeyCost = saveMeKeyCost;
            c.boosterOfferT = boosterOfferT;
            c.timeAttackLeft = timeAttackLeft;
            c.jetpackT = jetpackT;
            c.jetpackMax = jetpackMax;
            c.sneakersT = sneakersT;
            c.sneakersMax = sneakersMax;
            c.magnetT = magnetT;
            c.magnetMax = magnetMax;
            c.doubleScoreT = doubleScoreT;
            c.doubleScoreMax = doubleScoreMax;
            c.boardT = boardT;
            c.boardCd = boardCd;
            c.shieldT = shieldT;
            c.pogoT = pogoT;
            c.stumbleT = stumbleT;
            c.selectedChar = selectedChar;
            c.selectedBoard = selectedBoard;
            c.ownedCharsMask = ownedCharsMask;
            c.ownedBoardsMask = ownedBoardsMask;
            c.headstartTierUsed = headstartTierUsed;
            c.scoreBoosterTierUsed = scoreBoosterTierUsed;
            c.missionSet = missionSet;
            c.missionDoneMask = missionDoneMask;
            c.m0Prog = m0Prog;
            c.m0Goal = m0Goal;
            c.m1Prog = m1Prog;
            c.m1Goal = m1Goal;
            c.m2Prog = m2Prog;
            c.m2Goal = m2Goal;
            c.wordMask = wordMask;
            c.wordLen = wordLen;
            c.wordStreak = wordStreak;
            c.upgJetpack = upgJetpack;
            c.upgSneakers = upgSneakers;
            c.upgMagnet = upgMagnet;
            c.upgDouble = upgDouble;
            c.newHighScore = newHighScore;
            c.sfxEnabled = sfxEnabled;
            c.musicEnabled = musicEnabled;
            c.lastBoxRewardKind = lastBoxRewardKind;
            c.lastBoxRewardAmt = lastBoxRewardAmt;
            return c;
        }
    }
}
