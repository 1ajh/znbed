# znbed

A small, fast Android launcher: your top apps, a letter strip for everything else, and nothing running in the background.

- **Letters:** slide to a letter, lift, tap. Lifting never opens anything, and a drifting thumb doesn't lose your place.
- **Search:** swipe up and type. The best match sits right above the keyboard.
- **Calm icons:** one color and one shape for every app, or the originals, none, or a Nova/ADW icon pack.
- **Widgets that fit:** any app's widget gets its exact size, never scaled, lined up with your clock. Hold an empty part of home to add, resize, move or restyle them.
- **Yours:** 18 fonts plus your own, text size, bold, contrast, spacing, letter side and height.
- **Light:** native Kotlin and Android views, no services, no ads, no accounts.

Needs Android 12 or newer. Weather is next; see the [design and build plan](docs/superpowers/specs/2026-12-24-znbed-design.md).

## Build

Needs JDK 25 and the Android SDK (platform 37, build tools 37.0.0). Put the SDK path in `local.properties` as `sdk.dir=...`.

```
./gradlew testDebugUnitTest assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. It is signed with the debug key of the computer that built it, so a build from another computer won't install over yours.

The tests also draw every screen to `app/build/screens/`.

## Licences

The bundled fonts are under the SIL Open Font License; each one's text is beside it in `app/src/main/assets/fonts`.
