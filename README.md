# Rail Rush

A clean-room, 3-lane endless runner written in **[Blood](https://github.com/anomalyco/blood)** (`v0.0.25`) compiling from a single shared core engine to **macOS (Metal)**, **Browser (WebGL2 + WebAssembly)**, and **Android (ARM64 OpenGL ES 3.0 APK)**.

**[Play live in your browser on GitHub Pages](https://atulpatildbz.github.io/rail-rush/)**

## Features
- **120 Hz deterministic Blood simulation (`subway_core`)**: speed-invariant 3-lane switching, jumps, double-jumps, coyote time, fast-fall dive-to-roll, train roofs & climbable ramps, relative-position moving trains, stumble/pursuer loop, and 50,000u floating-origin reset.
- **Full Power-Ups & Hoverboards**: 7-level upgrades for Jetpack, Super Sneakers, Coin Magnet, and 2× Multiplier; 3-tier Headstart & Score Booster; Pogo Stick, Shield, Mystery Boxes, and 8 Hoverboards covering all special abilities (`SuperJump`, `StayLow`, `SuperSpeed`, `Speed`, `DoubleJump`, `SmoothDrift`, `ZapSideways`).
- **Meta-Game & Modes**: 8 unlockable runners, 30 Mission Sets (`1×`–`30×` multiplier), Daily Word Hunt, 6 curved-world city themes, and 4 game modes (`Classic`, `Time Attack`, `Floor Is Lava`, `Mystery Hurdles`).
- **Curved-World 3D Gouraud Renderer**: Pure Blood 3D projection feeding Metal (`pkg/ui`), WebGL2 (`subway_wasm.wasm`), and OpenGL ES 3.0 (`libsubway_android.so`), with procedural SFX & audio synthesis.

## Controls
- **Desktop**: `←`/`→` or `A`/`D` (change lane), `↑`/`W` (jump), `↓`/`S` (roll / fast-fall), `Space` (hoverboard / play), `1` (headstart), `2` (score booster), `P`/`Esc` (pause), `R` (restart)
- **Touch / Mobile**: Swipe left/right/up/down, double-tap for Hoverboard

## Build All 3 Targets
```sh
./scripts/build-all.sh
```
- **macOS**: `./build/macos/subway_macos`
- **Browser**: `python3 -m http.server 8080 -d build/web`
- **Android**: `adb install -r build/android/subway-debug.apk`
