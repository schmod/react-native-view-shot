# Minimal Android Repro: `captureRef()` + `TextureView` Overlays

A minimal pure-Android app that depends directly on `../android` (`:react-native-view-shot`) and runs the real `ViewShot` `captureRef` path (`tag = 1`) on a share card containing:

- A live `TextureView` drawing a mock map + route line
- An elevated badge (`elevation = 8dp`) added **before** the `TextureView` in child order (verifies `getZ()` ordering)
- A semi-transparent overlay pill on top of the `TextureView`
- A semi-transparent bottom banner straddling the `TextureView`'s bottom edge (verifies clipping avoids double-blending outside the `TextureView`)
- Mode toggles for **Visible**, **`opacity: 0`** (hidden share card), **Occluded** (covered by a red sibling banner that must _not_ appear in `captureRef`), **Offscreen**, **3D Tilt** (`rotationY = 45°` on the parent container), and **Overflow** (`TextureView` overflowing a native `clipChildren=true` container)

No Metro bundler or C++/NDK build is needed.

## Build & Install

```bash
JAVA_HOME=/home/andrew/.gradle/jdks/eclipse_adoptium-17-amd64-linux.2 \
ANDROID_HOME=/home/andrew/Android/Sdk \
../example/android/gradlew -p . assembleDebug --no-daemon

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.viewshotrepro/.MainActivity
```

## Comparing Old vs. Fixed Behavior

1. **With the fix (current working tree)**:
   - Build & install, tap **Capture Share Card via ViewShot.captureRef** in **Visible**, **opacity: 0**, and **Occluded** modes.
   - Expected: all 3 overlays (`5.2 km • OVERLAY PILL`, `ELEVATED (Z=8dp)`, and the straddling bottom banner with uniform tint) appear cleanly on top of the teal `TextureView`, and the red occluding banner never appears.

2. **Repro old behavior (upstream `HEAD`)**:
   ```bash
   git stash push -m "textureview-zorder-fix" -- android/src/main/java/fr/greweb/reactnativeviewshot/ViewShot.java
   # Rebuild and reinstall:
   ../example/android/gradlew -p repro-android assembleDebug --no-daemon
   adb install -r repro-android/app/build/outputs/apk/debug/app-debug.apk
   ```
   - Expected: the teal `TextureView` paints over the elevated badge, the overlay pill, and the top half of the straddling banner.
   - Restore the fix afterwards with `git stash pop`.
