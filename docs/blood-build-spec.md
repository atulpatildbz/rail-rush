# Blood `v0.0.25` Cross-Platform Build & Rendering Spec

Verified end-to-end on this machine (`Darwin arm64`, `blood 0.0.25 (store vintage #e480e909)`) for all three targets:
- **macOS (`macos-arm64`)** — native `Mach-O 64-bit executable arm64` using `pkg/ui` + `pkg/ui/app` (Metal GPU Gouraud triangle pipeline + 60fps loop + keyboard/swipe input).
- **Browser (`wasm32-unknown`)** — standalone 0-import `.wasm` cdylib + C header, verified live in Node.js (`WebAssembly.instantiate`).
- **Android (`android-arm64`)** — ARM64 ELF `.so` cdylib (`libsubway_android.so`, depending only on `libc.so` + `libdl.so`) + C JNI glue (`libsubway_jni.so`) + signed & verified `.apk` via `aapt2`, `javac --release 11`, `d8`, `zipalign`, `keytool`, and `apksigner`.

---

## 1. Machine Toolchain Paths (Verified)

| Tool | Verified Path | Notes |
|---|---|---|
| Blood CLI | `/Users/atul/.blood/bin/blood` | `blood 0.0.25 (store vintage #e480e909)` |
| WASM linker wrapper | `scripts/wasm-ld` | Executable script invoking NDK `lld -flavor wasm "$@"` |
| Android NDK | `/Users/atul/Library/Android/sdk/ndk/27.2.12479018` | Set `ANDROID_NDK_HOME` to this path |
| NDK LLVM bin | `$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin` | Contains `clang`, `lld`, `wasm-ld`, `aarch64-linux-android26-clang`, `llvm-nm`, `llvm-readelf` |
| Android Build-Tools | `/Users/atul/Library/Android/sdk/build-tools/35.0.0` | Contains `aapt2`, `d8`, `zipalign`, `apksigner` |
| Android Platform JAR | `/Users/atul/Library/Android/sdk/platforms/android-35/android.jar` | API 35 platform JAR (`android-36` also installed) |
| JDK (`javac`, `keytool`) | `/usr/bin/javac`, `/usr/bin/keytool` | Temurin OpenJDK 25.0.2 — **always pass `--release 11`** for `d8` compatibility |
| Node.js | `/opt/homebrew/bin/node` | Used for WASM smoke tests |

`scripts/wasm-ld` (kept in repo, `chmod +x`):
```sh
#!/bin/sh
exec /Users/atul/Library/Android/sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/darwin-x86_64/bin/lld -flavor wasm "$@"
```

---

## 2. Verified Workspace & Package Manifests

### `workspace.blood`
```blood
Workspace {
    members: ["subway_core", "subway_macos", "subway_wasm", "subway_android"]
}
```
> **Note:** `blood pkg lock` resolves `ui` + `ui.app` (11 verified dependencies) with **no extra `grants` required** in `workspace.blood`.

### `subway_core/package.blood`
Pure, capability-free shared simulation + 3D projection + `@repr(C)` frame buffer types:
```blood
Package {
    name: "subway_core"
    caps: []
}
```

### `subway_macos/package.blood`
Native macOS desktop app using Blood's `ui` and `ui.app` packages:
```blood
Package {
    name: "subway_macos"
    entry: "subway_macos.main"
    deps: [
        Dep { name: "subway_core" }
        Dep { name: "ui", source: .Blood, allow_ffi: true, allow_callbacks: ["blood_ui_live_relayout_cb"] }
        Dep { name: "ui.app", source: .Blood, allow_ffi: true }
    ]
}
```

### `subway_wasm/package.blood`
WASM32 `cdylib` exporting C-ABI symbols and linear memory (`--export-memory`):
```blood
Package {
    name: "subway_wasm"
    caps: []
    deps: [
        Dep { name: "subway_core" }
    ]
    ffi: Ffi {
        symbols: [
            "subway_create"
            "subway_destroy"
            "subway_step"
            "subway_input"
            "subway_copy_tris"
            "subway_hud"
        ]
        common: Link {
            ld_flags: ["--export-memory"]
        }
    }
}
```

### `subway_android/package.blood`
Android `arm64-v8a` `cdylib` exporting C-ABI symbols:
```blood
Package {
    name: "subway_android"
    caps: []
    deps: [
        Dep { name: "subway_core" }
    ]
    ffi: Ffi {
        symbols: [
            "subway_create"
            "subway_destroy"
            "subway_step"
            "subway_input"
            "subway_copy_tris"
            "subway_hud"
        ]
    }
}
```

> **v0.0.25 Gotcha — `ffi.symbols` is mandatory for `@export`:** Every `@export("name")` symbol in a package **must** be explicitly listed in `ffi: Ffi { symbols: [...] }` in that package's `package.blood`, otherwise `blood build` fails with `ffi.symbols does not admit C symbol ...`.

---

## 3. Verified Blood `v0.0.25` Code Patterns

### 3.1 Shared `@repr(C)` Triangle & HUD Buffers (`subway_core`)
```blood
namespace subway_core

@repr(C) @derive(Copy)
pub struct RenderTri {
    pub ax: f32
    pub ay: f32
    pub bx: f32
    pub by: f32
    pub cx: f32
    pub cy: f32
    pub color_a: u32   // 0xAARRGGBB (or RGBA — match your host unpacker)
    pub color_b: u32
    pub color_c: u32
    pub flags: u32     // bitmask: 8=TRI_SHARP_AB, 16=TRI_SHARP_BC, 32=TRI_SHARP_CA
}

@repr(C) @derive(Copy)
pub struct HudState {
    pub score: u32
    pub coins: u32
    pub lane: i32
    pub tri_count: u32
    pub speed: f32
    pub alive: u32
}
```
Verified C11 layout emitted by `--emit-header`:
- `sizeof(subway_core_RenderTri) == 40`, `alignof == 4`
- `sizeof(subway_core_HudState) == 24`, `alignof == 4`

### 3.2 macOS Rendering, 60fps Loop, Keyboard & Swipe Input (`subway_macos`)

#### Critical Discovery: `v.tris(...)` vs `v.canvas(...)` Triangle Cap
- **`ui.canvas.Ctx.tri` / `Ctx.tri_solid` inside `v.canvas(...)` is hard-capped at `ui.canvas.CTX_TRIS == 128` triangles per canvas**; any triangles beyond 128 are silently dropped (`c.dropped += 1`).
- **`ui.View.tris(mut v, batch)` (and `ui.View.tri(mut v, tri)`) has NO 128-triangle cap** — it appends directly to `v.decl.tris` (`Vec<ui.engine.TriAt>`), which feeds `ui`'s Metal hardware Gouraud triangle pipeline (`PIPE_TRI`, 64-byte `TriInst`, dynamically resized `MTLBuffer` up to `device.maxBufferLength / 64`).
- **Seam-free 3D meshes in Metal:** `ui`'s Metal fragment shader (`tri_fs`) applies analytical edge AA by default, which can cause hairline background bleed between adjacent triangles of a 3D quad. Pass sharp edge flags on shared interior edges:
  - `ui.engine.TRI_SHARP_AB` (`8u32`)
  - `ui.engine.TRI_SHARP_BC` (`16u32`)
  - `ui.engine.TRI_SHARP_CA` (`32u32`)
  - All three (`56u32`) for fully crisp interior mesh triangles, or only the diagonal edge for anti-aliased silhouettes.
- **Recommendation for 3D scene rendering on macOS:** Use `v.tris(batch)` for the 3D scene (hundreds/thousands of triangles per frame, verified with 500 tris in headless test) and optionally `v.canvas(...)` for small vector/stroke HUD accents (<128 tris).

#### Complete Verified macOS Pattern (`ui.app.Runner` for Immediate 60fps + `ui.app.run` Alternative)
```blood
namespace subway_macos

@derive(Copy, Eq)
pub enum Msg {
    Tick
    Left
    Right
    Jump
    Roll
    Hoverboard
    Quit
}

pub struct AppState {
    pub game: subway_core.Game
    pub frame: u64 = 0u64
}

priv fn unpack_color(argb: u32) -> ui.Color {
    let a = ((argb >> 24u32) & 0xFFu32).to_f32() / 255.0
    let r = ((argb >> 16u32) & 0xFFu32).to_u8()
    let g = ((argb >> 8u32) & 0xFFu32).to_u8()
    let b = (argb & 0xFFu32).to_u8()
    ui.Color.srgb(r, g, b, a)
}

priv fn draw_game(s: AppState, mut v: ui.View<Msg>) {
    let vw = v.width()
    let vh = v.height()
    let no_mods = ui.Mods {}

    let root_style = v.style(ui.Style.plain().with_bg(ui.Color.srgb(18u8, 22u8, 34u8, 1.0)))
    v.stack("root", ui.Box { w: .Fill, h: .Fill, style: root_style }) { mut v =>
        // Keyboard bindings: Arrow keys, WASD, Space, Escape
        v.key(.Left, no_mods, Msg.Left)
        v.key(.Right, no_mods, Msg.Right)
        v.key(.Up, no_mods, Msg.Jump)
        v.key(.Down, no_mods, Msg.Roll)
        v.key(.Space, no_mods, Msg.Hoverboard)
        v.key(.Char { ch: 97u32 }, no_mods, Msg.Left)   // 'a'
        v.key(.Char { ch: 100u32 }, no_mods, Msg.Right) // 'd'
        v.key(.Char { ch: 119u32 }, no_mods, Msg.Jump)  // 'w'
        v.key(.Char { ch: 115u32 }, no_mods, Msg.Roll)  // 's'
        v.key(.Escape, no_mods, Msg.Quit)

        // Pointer swipe / drag gesture
        v.on_drag { ev =>
            match ev.kind {
                .End => {
                    let dx = ev.x - ev.start_x
                    let dy = ev.y - ev.start_y
                    let ax = if dx < 0.0 { -dx } else { dx }
                    let ay = if dy < 0.0 { -dy } else { dy }
                    if ax > 24.0 || ay > 24.0 {
                        if ax >= ay {
                            if dx < 0.0 { .Some(Msg.Left) } else { .Some(Msg.Right) }
                        } else {
                            if dy < 0.0 { .Some(Msg.Jump) } else { .Some(Msg.Roll) }
                        }
                    } else {
                        .None
                    }
                }
                _ => .None
            }
        }

        // Uncapped 3D Gouraud triangle batch (renders behind later sibling HUD nodes)
        let batch: Vec<ui.engine.TriInst> = Vec.with_capacity(s.game.tris.len())
        for t in s.game.tris {
            batch.push(ui.engine.tri_inst(
                t.ax, t.ay, t.bx, t.by, t.cx, t.cy,
                unpack_color(t.color_a),
                unpack_color(t.color_b),
                unpack_color(t.color_c),
                1.0,
                ui.engine.NO_CLIP,
                t.flags,
            ))
        }
        v.tris(batch)

        // Optional small vector HUD accent (remember: CTX_TRIS = 128 cap per canvas!)
        v.canvas("hud_accent", ui.Size { w: vw, h: 48.0 }) { mut ctx, _t =>
            ctx.tri_solid(
                ui.canvas.Pt.new(10.0, 10.0),
                ui.canvas.Pt.new(34.0, 10.0),
                ui.canvas.Pt.new(22.0, 32.0),
                ui.Color.srgb(255u8, 210u8, 0u8, 1.0),
                0u32,
            )
        }

        // Crisp native text HUD overlay
        let hud_style = v.style(
            ui.Style.plain()
                .with_color(ui.Color.srgb(255u8, 255u8, 255u8, 1.0))
                .with_font(ui.Font.sized(20.0, 0u8))
        )
        v.col("hud", ui.Box { pad: ui.Insets.all(16.0), gap: 6.0 }) { mut v =>
            v.text("score", "SCORE ${s.game.score}  LANE ${s.game.lane}", hud_style)
        }
    }
}

// Recommended 60fps entry: ui.app.Runner + sh.every("tick", std.time.millis(16), Msg.Tick) + sh.frame()
pub fn main() -> u8 {
    provide { ui.WindowHost } {
        let s = AppState { game: subway_core.new_game() }
        let r = ui.app.Runner.open<u32, Msg>()
        defer r.close()
        while r.next(
            mut s,
            { _s, mut sh =>
                sh.window(0u32, "Subway Surfers", 480.0, 800.0)
                sh.every("tick", std.time.millis(16), Msg.Tick)
                sh.frame()
            },
            { _win, s, mut v => draw_game(s, mut v) },
            { mut s, move msg, mut cmds =>
                match move msg {
                    Msg.Tick => {
                        s.frame += 1u64
                        subway_core.step(mut s.game, 1.0 / 60.0)
                    }
                    Msg.Left => subway_core.move_left(mut s.game)
                    Msg.Right => subway_core.move_right(mut s.game)
                    Msg.Jump => {}
                    Msg.Roll => {}
                    Msg.Hoverboard => {}
                    Msg.Quit => cmds.quit()
                }
            },
        ) {}
        0u8
    }
}
```

#### Note on `ui.app.run` vs `ui.app.Runner`
- `ui.app.Runner` with `sh.every("tick", std.time.millis(16), Msg.Tick)` + `sh.frame()` starts ticking at 60fps automatically on frame 0 with no bootstrap click needed.
- `ui.app.run(title, w, h, move state, draw, on)` works too; inside `on`, self-reschedule with `cmds.after(std.time.millis(16), Msg.Tick)` (and note: `std.time.millis(16)` is the `std.time.Duration` constructor — there is no `Duration.from_millis`).
- For raw pointer/mouse/key-up events (e.g. double-tap hoverboard or key hold), `v.on_input { move ev => ... }` receives `ui.InputEvent { kind: ui.InputKind, x, y, rect, mods, time_ns }` returning `ui.Reply.Send(msg) | .Take | .Pass`.
- **`provide { ui.WindowHost }` rule:** Without an `ffi` block in `subway_macos/package.blood`, `provide { ui.WindowHost } { ... }` is **only** permitted directly inside `pub fn main()` (or a `test`). Any helper called from `main` must instead declare `needs { ui.WindowHost }`.

#### Headless macOS Rendering Unit Test (`blood test`)
```blood
test "v.tris submits 500 triangles without the 128-tri canvas cap" {
    let w = ui.Scene.open<Msg>(32u64, 480.0, 800.0)
    let sh = ui.Window.headless(.Dark)
    let s = AppState { game: subway_core.new_game() }
    // ... populate 500 tris in s.game.tris ...
    let _ = w.step_with(s, mut sh, ui.OutlineText {}, draw_game)
    assert sh.core.fb.tris.len() >= 500u64
}
```

### 3.3 Safe Stateful C-ABI Exports for WASM & Android (`std.hot`)
Blood `v0.0.25` provides `std.hot` opaque `u64` box handles with **zero `std.Unsafe`**:
- Use `std.hot.box_new(val)` on single-threaded WASM (`wasm32-unknown`).
- Use `std.hot.box_new_shared(val)` on Android (`android-arm64`) so UI thread (`input`) and GL thread (`step`/`copy_tris`) safely share the handle (`Game` is automatically `std.Portable + std.Storable` when it contains only owned values/primitives/`Vec`s).

```blood
namespace subway_wasm // (or subway_android with box_new_shared)

@export("subway_create")
pub fn create() -> u64 {
    std.hot.box_new(subway_core.new_game()) // Android: std.hot.box_new_shared(...)
}

@export("subway_destroy")
pub fn destroy(handle: u64) -> u32 {
    if std.hot.try_box_drop<subway_core.Game>(handle) { 1u32 } else { 0u32 }
}

@export("subway_step")
pub fn step(handle: u64, dt: f32) -> u32 {
    std.hot.try_with_box_mut<subway_core.Game, u32>(handle) { mut g =>
        subway_core.step(mut g, dt)
        g.tris.len().to_u32()
    } ?? 0u32
}

@export("subway_input")
pub fn input(handle: u64, action: u32) -> u32 {
    std.hot.try_with_box_mut<subway_core.Game, u32>(handle) { mut g =>
        if action == 1u32 { subway_core.move_left(mut g) }
        else if action == 2u32 { subway_core.move_right(mut g) }
        1u32
    } ?? 0u32
}

@export("subway_copy_tris")
pub fn copy_tris(handle: u64, mut out: [subway_core.RenderTri]) -> u32 {
    std.hot.try_with_box<subway_core.Game, u32>(handle) { g =>
        let n = std.num.min(g.tris.len(), out.len())
        for i in 0..n { out[i] = g.tris[i] }
        n.to_u32()
    } ?? 0u32
}

@export("subway_hud")
pub fn hud(handle: u64, mut out: subway_core.HudState) -> u32 {
    std.hot.try_with_box<subway_core.Game, u32>(handle) { g =>
        out = subway_core.hud(g)
        1u32
    } ?? 0u32
}
```

#### Generated C-ABI Signatures (`--emit-header`)
- `mut out: [subway_core.RenderTri]` lowers to `(subway_core_RenderTri *out_ptr, size_t out_len)` (in WASM: `(i32 ptr, i32 len)`).
- `mut out: subway_core.HudState` lowers to `(subway_core_HudState *out)` (in WASM: `(i32 ptr)`).
- `u64` handles lower to `uint64_t` in C, `jlong` in JNI, and `BigInt` in JS/WebAssembly.
- **Native thread hook:** On Android (and any native cdylib host), call `blood_thread_enter()` once per foreign thread (e.g. in JNI `create` / GL thread init) and check `blood_last_trap_code()` if debugging traps.

---

## 4. Verified Build & Smoke-Test Commands

Always ensure `blood` is on `PATH`:
```sh
export PATH="/Users/atul/.blood/bin:$PATH"
```

### 4.1 Workspace Lock, Check, Lint & Test
```sh
blood pkg lock
blood check
blood lint
blood test
```

### 4.2 macOS (`macos-arm64`) Native Binary
```sh
mkdir -p build/macos
blood build subway_macos.main -o build/macos/subway_macos
file build/macos/subway_macos
# -> Mach-O 64-bit executable arm64
```

### 4.3 Browser (`wasm32-unknown`) `.wasm` Module + Node.js Verification
```sh
mkdir -p build/web
BLOOD_WASM_LD="$PWD/scripts/wasm-ld" \
BLOOD_CC="/Users/atul/Library/Android/sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/darwin-x86_64/bin/clang" \
blood build subway_wasm \
  --target wasm32-unknown \
  --emit cdylib \
  --emit-header build/web/subway_wasm.h \
  -o build/web/subway_wasm.wasm
```

Verified JS / WebAssembly integration contract:
- **Zero imports** (`WebAssembly.instantiate(mod, {})`).
- **Exports:** `memory`, `__wasm_call_ctors`, `blood_alloc(size, align)`, `blood_free(ptr, size)`, `__blood_last_trap_ptr`, plus all `@export` symbols.
- Call `if (e.__wasm_call_ctors) e.__wasm_call_ctors();` once after instantiation.
- Always coerce returned `u32` pointers/counts with `>>> 0` in JS, and recreate `DataView` / `Float32Array` / `Uint32Array` views if `memory.buffer` detaches after `memory.grow`.

Node.js smoke test:
```sh
node -e '
const fs = require("fs");
(async () => {
  const bytes = fs.readFileSync("build/web/subway_wasm.wasm");
  const { instance } = await WebAssembly.instantiate(bytes, {});
  const e = instance.exports;
  if (typeof e.__wasm_call_ctors === "function") e.__wasm_call_ctors();
  const h = e.subway_create();
  e.subway_input(h, 2);
  const nTris = e.subway_step(h, 1 / 60) >>> 0;
  const triBuf = e.blood_alloc(40 * Math.max(nTris, 1), 16) >>> 0;
  const hudBuf = e.blood_alloc(24, 16) >>> 0;
  const copied = e.subway_copy_tris(h, triBuf, Math.max(nTris, 1)) >>> 0;
  e.subway_hud(h, hudBuf);
  const dv = new DataView(e.memory.buffer);
  console.log({ copied, score: dv.getUint32(hudBuf, true), lane: dv.getInt32(hudBuf + 8, true) });
  e.blood_free(triBuf, 40 * Math.max(nTris, 1));
  e.blood_free(hudBuf, 24);
  e.subway_destroy(h);
})();
'
```

### 4.4 Android (`android-arm64`) `.so` + JNI Glue + Signed `.apk`

#### Step 1: Build Blood `libsubway_android.so` & Header
```sh
mkdir -p build/android/native
ANDROID_NDK_HOME="/Users/atul/Library/Android/sdk/ndk/27.2.12479018" \
blood build subway_android \
  --target android-arm64 \
  --emit cdylib \
  --emit-header build/android/native/subway_android.h \
  -o build/android/native/libsubway_android.so

# Verify ELF64 ARM64 & exported symbols (depends only on libc.so, libdl.so):
file build/android/native/libsubway_android.so
/Users/atul/Library/Android/sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-nm \
  -D --defined-only build/android/native/libsubway_android.so
```

#### Step 2: Compile Minimal C JNI Glue (`libsubway_jni.so`)
A thin ~35-line C JNI bridge translates Java `ByteBuffer` (`GetDirectBufferAddress`) directly into zero-copy calls to `subway_copy_tris` and `subway_hud` using the generated `subway_android.h` (calling `blood_thread_enter()` on entry):
```sh
NDK_BIN="/Users/atul/Library/Android/sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/darwin-x86_64/bin"
mkdir -p build/android/apk_stage/lib/arm64-v8a

"$NDK_BIN/aarch64-linux-android26-clang" -shared -fPIC -O2 \
  -I build/android/native \
  android/jni/jni_bridge.c \
  -L build/android/native -lsubway_android \
  -Wl,-soname,libsubway_jni.so \
  -o build/android/apk_stage/lib/arm64-v8a/libsubway_jni.so

cp build/android/native/libsubway_android.so \
   build/android/apk_stage/lib/arm64-v8a/libsubway_android.so
```
In Java (`NativeBridge.java`), load in dependency order:
```java
static {
    System.loadLibrary("subway_android");
    System.loadLibrary("subway_jni");
}
```

#### Step 3: Package, Align & Sign Installable `.apk` (No Gradle Required)
```sh
SDK="/Users/atul/Library/Android/sdk"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"

# 1. Link manifest/resources
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest android/AndroidManifest.xml \
  -o build/android/base.apk

# 2. Compile Java sources (JDK 25 MUST pass --release 11 for d8!)
mkdir -p build/android/classes
javac --release 11 \
  -classpath "$PLATFORM" \
  -d build/android/classes \
  $(find android/src -name '*.java')

# 3. Convert .class -> classes.dex
"$BT/d8" --min-api 26 --lib "$PLATFORM" \
  --output build/android/apk_stage \
  $(find build/android/classes -name '*.class')

# 4. Merge uncompressed .so (-0 required for mmap loading!) + classes.dex
cp build/android/base.apk build/android/unaligned.apk
(cd build/android/apk_stage && \
  zip -q -0 -r "$OLDPWD/build/android/unaligned.apk" lib && \
  zip -q -r "$OLDPWD/build/android/unaligned.apk" classes.dex)

# 5. Page-align native libs (-p 4)
"$BT/zipalign" -f -p 4 build/android/unaligned.apk build/android/aligned.apk

# 6. Create debug keystore once
[ -f build/android/debug.keystore ] || \
  keytool -genkeypair -noprompt -keystore build/android/debug.keystore \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"

# 7. Sign (v2 + v3 schemes) and verify
"$BT/apksigner" sign \
  --ks build/android/debug.keystore \
  --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
  --out build/android/subway-debug.apk \
  build/android/aligned.apk

"$BT/apksigner" verify --verbose build/android/subway-debug.apk
```

---

## 5. Blood `v0.0.25` Gotchas Checklist

1. **`ui.canvas.Ctx.tri` caps at 128 triangles (`CTX_TRIS = 128`).** Use `v.tris(batch)` (`ui.View.tris`) for 3D scenes — no cap, direct Metal `PIPE_TRI` submission.
2. **Use `TRI_SHARP_AB | TRI_SHARP_BC | TRI_SHARP_CA` (56u32)** on shared interior mesh edges to prevent analytical AA background bleed between adjacent triangles on macOS Metal.
3. **`ffi.symbols` is required for `@export`.** List every `@export("...")` name in `package.blood` under `ffi: Ffi { symbols: [...] }`.
4. **`provide { ui.WindowHost }` only in `main()` or tests** (unless the package itself declares `ffi`). Helper functions should take `needs { ui.WindowHost }`.
5. **Duration constructor is `std.time.millis(16)`**, not `Duration.from_millis(16)`.
6. **Persistent state across `@export` calls uses `std.hot.box_new` (WASM) / `std.hot.box_new_shared` (Android)** — zero `std.Unsafe`, type-safe opaque `u64` handles.
7. **No `staticlib` on Android** (`blood guide ffi` explicitly excludes Android for `--emit staticlib`); always use `--emit cdylib` (`libsubway_android.so`).
8. **JDK 25 `javac` requires `--release 11`** before running Android `d8`, and `.so` files in the APK must be zipped uncompressed (`zip -0`) + page-aligned (`zipalign -p 4`).
9. **Blood syntax reminders:** no `let mut`, no `/* */` comments, no `as` casts (use `.to_f32()`, `.to_u32()`, `.to_u8()`), no trailing semicolons, explicit `mut` and `move` at non-dot call sites (`subway_core.step(mut g, dt)`).
