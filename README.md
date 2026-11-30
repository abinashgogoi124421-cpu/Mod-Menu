# Mod-Menu

A GameGuardian-style memory scanner, editor and freezer that runs as a floating mod menu inside the app you patch. It is an Xposed module that you embed with NPatch. No root, no PC and no Android Studio are needed. Everything builds on GitHub Actions.

> Use it only on offline or single-player games and apps. Online games can detect memory editing and ban the account.

## Features

- **Floating bubble**: a draggable **M** button that snaps to the screen edge. Tap it to open the panel. Drag the panel by its title bar.
- **Value types**: `I8`, `I16`, `I32` (DWORD), `I64` (QWORD), `F32`, `F64`, `HEX` bytes with `??` wildcards, and text as `TXT8` (UTF-8) or `TXT16` (UTF-16). Text works in any language.
- **Scan modes**: Exact, Range, Changed, Same, Up, Down, +By and −By.
- **Regions**: ANON, JAVA, C-DATA, STACK and OTHER chips, plus a READ-ONLY toggle.
- **Results**: paged list with live values. Each row has SAVE, EDIT and HEX. There is also ALL > SAVED (first 500) and SET ALL.
- **Saved list**: live values, edit, per-item FREEZE, FREEZE ALL, UNFREEZE, REMOVE ALL, and a freeze interval of 10, 30, 100 or 250 ms. Tap an item's type tag to reinterpret it as another numeric type.
- **Hex browser**: view and edit raw bytes at any address, with an I32/F32/I64/F64 decode line.

## How it works

The module hooks `Activity.onResume` and `Activity.onPause` in the patched app. It adds the bubble to the current activity's window, so no overlay permission is needed. Scanning reads and writes the app's own memory through `/proc/self/mem`, after listing regions from `/proc/self/maps`. It can only touch the app it is patched into.

## Build (GitHub Actions)

1. Create a repository and add every file from the project, keeping the exact paths.
2. Open **Actions**, choose **Build APK**, then **Run workflow**.
3. When the run is green, download the `apk` artifact and extract `app-debug.apk`.
4. Install it. It appears as **MemScan Mod**.

Build setup: AGP 8.2.2, Gradle 8.9, JDK 17, compileSdk 34, minSdk 24, targetSdk 34. The workflow only runs when you start it.

## Patch a game with NPatch

1. Open NPatch and choose the game APK.
2. Select the embedded or integrated modules option and tick **MemScan Mod**.
3. Patch the game.
4. Uninstall the original game, then install the patched APK.
5. Open the patched game and tap the floating **M**.

## Find a coin, point or health value

1. Open **SCAN**, pick a type (start with `I32`), enter your current value and press **NEW SCAN**.
2. Go back to the game and change the value by spending, earning or getting hit.
3. Open the panel again, enter the new value and press **NEXT SCAN**. For values you cannot see, use Changed, Same, Up or Down instead.
4. Repeat until only a few results remain.
5. Press **SAVE**, then **EDIT** to write a new value, or **FREEZE** to keep it locked.

Tips:

- If `I32` finds nothing, try `F32`, `I64` or `F64`. Health is often a float.
- If nothing is found, also turn on the **OTHER** chip.
- Use **Range** when the value is shown rounded or you only know roughly how big it is.
- NEW SCAN accepts Exact or Range. The other modes work in NEXT SCAN.

## Limits

- No "unknown initial value" first scan. Start with an exact value or a range.
- Results are capped at 2,000,000. If you hit the cap, search a more specific value or use fewer regions.
- Addresses change every time the game launches, so the saved list is not kept between runs.
- Games that check their own memory or verify saves server-side may ignore or reject edited values.
- Some devices block `/proc/self/mem` through SELinux. If the panel reports that it cannot open it, nothing in the app can fix that.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| Build fails on `de.robv.android.xposed:api:82` | The Xposed repo was slow or down. Re-run the workflow later. |
| No bubble in the game | Re-patch with MemScan Mod ticked as an embedded module and install over a fully uninstalled original. |
| Patched app will not install | Uninstall the original app first, because the signatures differ. |
| 0 results | Try another type, enable more regions, and check the value you typed. |
| Write failed | The address moved or is not writable. Run a fresh scan. |

## Project layout

- `.github/workflows/build.yml`: manual build workflow
- `settings.gradle`, `build.gradle`, `gradle.properties`: Gradle setup
- `app/build.gradle`: app module setup
- `app/src/main/AndroidManifest.xml`: Xposed metadata and the info screen
- `app/src/main/assets/xposed_init`: module entry point
- `app/src/main/java/com/memscan/mod/Entry.java`: hooks into the host app
- `app/src/main/java/com/memscan/mod/Engine.java`: scanning, editing and freezing engine
- `app/src/main/java/com/memscan/mod/Panel.java`: bubble and panel UI
- `app/src/main/java/com/memscan/mod/InfoActivity.java`: usage screen shown when the module APK is opened

## Disclaimer

For learning and for modifying your own offline or single-player games. You are responsible for how you use it.