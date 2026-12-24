# znbed

A small, fast Android launcher: your top apps, a letter strip for everything else, and nothing running in the background.

- **Letters:** slide to a letter, lift, tap. Lifting never opens anything, and a drifting thumb doesn't lose your place.
- **Search:** swipe up and type. The best match sits right above the keyboard.
- **Calm icons:** one color for every app, solid or as drawn lines, or the originals, none, or a Nova/ADW icon pack.
- **Widgets that fit:** any app's widget gets its exact size, square if you like, never scaled, lined up with your clock. Hold an empty part of home to add, resize, move, stack or restyle them.
- **Weather:** in the date area or as a widget, with the full forecast on tap, refreshed when you open home. It keeps working offline from the last forecast and says how old it is.
- **What's next:** your next alarm and event under the date, plus znbed's own Next events and Note widgets.
- **Yours:** 18 fonts plus your own, colors, wallpaper, text size, contrast, spacing, letter side and height, swipe down. Save it all to a file.
- **Light:** native Kotlin and Android views, no services, no ads, no accounts. See [Privacy](PRIVACY.md).

Needs Android 12 or newer. See the [design and build plan](docs/superpowers/specs/2026-12-24-znbed-design.md).

## Build

Needs JDK 25 and the Android SDK (platform 37, build tools 37.0.0). Put the SDK path in `local.properties` as `sdk.dir=...`.

```
./gradlew testDebugUnitTest assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. Without your own key it is signed with the debug key of the computer that built it, so a build from another computer won't install over yours.

### Your own key

Make one before you share the app, and keep it safe: only updates signed with the same key can install over it. `keytool` asks you for a password.

```
keytool -genkeypair -keystore znbed.jks -alias znbed -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` in the project folder. Git ignores both files.

```
storeFile=znbed.jks
storePassword=...
keyAlias=znbed
keyPassword=...
```

Changing keys means uninstalling the old build first, so save a backup in znbed's settings before you do.

The tests also draw every screen to `app/build/screens/`.

## Licence

You can use, change and share znbed under the [znbed Noncommercial Share-Source License](LICENSE.md). In short:

- **Noncommercial only.** No selling it, no ads in it, no using its code in a paid product.
- **Share the source.** If you share a fork, or anything that uses znbed's code, its full source must be public under the same licence.
- **Give credit.** Name znbed and 1ajh, link to this page, and say if you changed something.

Changes you keep to yourself don't have to be published. Because of the noncommercial rule this is "source available", not open source in the usual sense. Want to do something it doesn't allow? Open an issue and ask.

By sending a pull request you agree that your changes are shared under the same licence.

## Credits

Weather data by [Open-Meteo.com](https://open-meteo.com/) (free for non-commercial use). znbed sends it only a position rounded to about 10 km, or the city you pick.

The bundled fonts are under the SIL Open Font License; each one's text is beside it in `app/src/main/assets/fonts`. The line icons come from [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) by the Lawnchair team, repacked by `tools/lawnicons.py`. They, AndroidX and Kotlin are under the [Apache License 2.0](app/src/main/assets/apache-2.0.txt).
