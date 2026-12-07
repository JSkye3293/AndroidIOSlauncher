# Fold Home

An iOS-style home screen launcher for Android, written for foldables (built around the Galaxy Z Fold):
one Kotlin/Jetpack Compose app, no third-party libraries.

## Build & install
1. Open this folder in Android Studio (Ladybug or newer, JDK 17) and let it sync, **or** run `./gradlew assembleDebug`.
2. Install `app/build/outputs/apk/debug/app-debug.apk` (Run in Android Studio, or `adb install`).
3. Open **Fold Home** from your current launcher once. It offers to import your layout and to become the default home app
   (or: Settings > Apps > Default apps > Home app).

> This project has **not been compiled or run yet** - it was written without access to the Android SDK. Expect to fix a
> few compile errors / rough edges on the first build.

## What's in it
- iOS-like look: uniform rounded-square icons, white labels, translucent dock, page dots, folders with 3x3 previews.
- Long-press (or long-press empty space) for jiggle mode: drag to reorder, drag onto an icon to make a folder, drag to the
  edge to change page, (-) badge to remove from home / uninstall. "Done" exits.
- Swipe down on the home screen = search. Last page = App Library (grouped by app category).
- Foldable aware: the grid is computed from the window size, so the cover screen gets ~4 columns and the unfolded screen
  gets 7-8; the home screen is one ordered list that is re-paginated when you fold/unfold. Half-open "tabletop" posture moves
  everything onto the lower half. Fold/unfold doesn't restart the activity.
- Layout import ("Import layout" in jiggle mode, or on first run):
  1. Scans installed launchers for their `favorites` content provider (One UI Home, Launcher3, ...) and rebuilds home screen
     order, folders and dock. Apps you didn't have on the home screen go to the App Library.
  2. If the old launcher refuses access (likely on One UI - these providers are often permission-protected), export it from a
     computer and import the file:
     `adb shell content query --uri content://com.sec.android.app.launcher.settings/favorites > favorites.txt`
     (the authority is shown in the scan results), copy the file to the phone, choose "Open adb export file...".

## Known gaps
- Widgets are not supported (skipped on import). Shortcuts/deep shortcuts are skipped too.
- No icon packs / themed icons; work-profile apps are not shown (primary user only).
- Folder pages (more than 12-16 apps) just scroll; no multi-page folders.
- iOS-style blur uses the system window blur where the device allows it; otherwise a dark scrim.
