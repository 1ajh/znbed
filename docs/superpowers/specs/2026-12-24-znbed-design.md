# znbed: design and build plan

Items marked **(my call)** were not specified by you. Change any of them.

## Why

Niagara's list is great, but its weather doesn't work for you, it scales widgets instead of adapting them, it centers them awkwardly, and it gives you little room to customize them. Niagara and AIO also stop refreshing if you turn off their background service.

znbed keeps the calm list, does widgets properly, and refreshes when you look at it, with no background service.

**Goals:** instant, simple, hard to misuse, deeply customizable, very light on battery.

**Not included:** feeds, accounts, ads, analytics, AI, multiple home pages.

**It has failed if:** a widget is ever stretched, a letter slide ever opens an app, weather is stale after you've been looking at home with a connection, or you must configure things before it's usable.

## Home screen

Based on your current setup: black background, large clock, six apps, letters on the right.

```
 00:52
 Thu, Dec 24 · 50% · 41° Cloudy
 ┌──────────┐ ┌──────────┐
 │ Finch    │ │ 41°      │
 │          │ │ 38 36 35 │
 └──────────┘ └──────────┘       ★
 (o) Firefox                     A
 (o) Discord                     B
 (o) TikTok                      C
 (o) YouTube                     ·
 (o) Apple Music                 ·
 (o) SoundCloud                  Z
```

- The clock, widgets and icons share one left margin.
- Home never scrolls. Up to 8 top apps, pinned by you. Empty slots can be filled from what you launch in znbed; this needs no usage-access permission.
- Swipe up: search, with the keyboard open. Swipe down: notifications.
- Long-press an app: its shortcuts, plus pin, rename, hide, app info, uninstall.
- Home button: always returns to this exact view.

### Layout as of version 0.2

- Time at the top to look at; widgets in the middle; top apps, search and settings at the bottom, in thumb reach.
- Compact by default: 48dp rows, 30dp icons. Section letters sit in the margin and take no rows.
- Sliding to a letter puts its apps mid-screen and dims the rest.
- Search results grow up from the field, best match nearest the keyboard.
- Settings has a live preview, text size, spacing, letter side, vibration, 18 bundled fonts plus the system font, and font import.

### Changes in version 0.3

- Letters: at most 56% of the height, 72dp above the bottom by default (low, middle, high). Drifting inward with a thumb arc no longer locks; only a move past about 42% of the width does.
- Icons: calm (default, light symbol on a dark disc), original, none, or any Nova/ADW icon pack. Apps a pack misses use its frame, or calm.
- Accessibility: letters act as a slider for screen readers, named screens and actions, a longer Undo if Android is set to give more time, bold, high contrast, huge text, and layouts that hold up at 200% system font size.

### Changes in version 0.4

- Calm icons are one color for every app. The app's own symbol is used where it exists; otherwise znbed finds what stands out from the icon's background, and falls back to the first letter.
- Settings is a short menu with a page per topic, controls in thumb reach, and the preview on pages that change the look.
- The settings button sits under the last letter, in line with search. Letter height is normal or high.

### Changes in version 0.5

- App widgets: tiles flow left to right and wrap on the 6-column grid, so they can't overlap. If space gets short they lose height down to their own minimum; the last row is left out rather than scaled.
- Hold empty space (or Settings > Widgets) to edit. A corner handle resizes; a bar at the bottom moves, styles and removes, with Undo.
- Styles: black and white, dark background, rounded corners, space inside, use for all. Alignment is one setting for all widgets: left, center or right.
- The date line shows the battery level.
- Not done yet: stacks, dragging to reorder, borders, opacity and labels.

### Changes in version 0.6

- Weather is off until you pick your area or a city. It shows as a line under the date, or as znbed's own widget, which adds hours and then days as it gets more room.
- Refreshes when home opens or the connection returns, if it is over an hour old. Offline, it shows the saved forecast for the current hour with its age, and nothing once the forecast has run out.
- Not done yet: next alarm, calendar and note widgets.

## Widgets

### Adapt, never scale

1. The widget shelf is a 6-column grid **(my call)**. Tiles can sit side by side.
2. When a tile is placed or resized, znbed tells the widget its exact size. The widget's app then supplies a layout for that size. znbed never applies a scale transform.
3. Resize handles stop at the limits the widget declares.
4. A widget that can't resize keeps its natural size and is aligned, not stretched. Left is the default; center and right are options. The space beside it can hold another tile.
5. Widgets can be stacked in one tile. Swipe sideways to change.
6. If a tile won't fit, znbed offers a smaller size or a stack. It never pushes your apps off screen.
7. A broken widget shows a "tap to reload" tile and cannot crash home.

### Accessorize

Each tile, from any app, has: alignment, inner padding, corner radius, background (none, color, translucent), border, opacity and optional label. A **mono** option turns a colorful widget grayscale to match a black-and-white setup. "Apply to all tiles" copies a style.

**Limit:** another app draws the inside of its own widget. znbed controls size, placement, frame and grayscale, but can't rearrange its contents or change its font.

### znbed's own widgets

They use your font and colors, and have layouts for small, wide and tall tiles.

- Clock and date
- Weather: now, next hours, next days
- Battery
- Next alarm
- Next calendar event (asks for calendar access only when added)
- Note

**Left out of version 1 (my call):** built-in music controls and notification dots. Both need notification access, which keeps a listener running. Music apps' own widgets still work.

## Letter rail

Your rail has about 25 letters in a narrow strip, so each one is a tiny target. Fixes:

- The touch area is at least 48dp wide, wider than the visible letters.
- Only letters that have apps are shown.
- A large preview of the letter appears beside your finger, not under it.
- The selection sticks: your finger must move clearly into the next letter before it changes, so a wobble does nothing.
- One light haptic tick per letter.
- Slide inward to lock the current letter, then lift without it jumping.
- Lifting never opens anything. Taps on the list are ignored for 150 ms after lifting.
- Slide to the star to cancel and return home.
- Right side by default; left or both are options.

## Refresh without a background service

- Opening home draws the last saved state immediately, then refreshes what is old.
- Weather refreshes if it is over 60 minutes old. If offline, it shows the last result and its age, and retries when the connection returns while home is visible.
- Clock and battery listen for changes only while home is visible.
- App widgets reconnect whenever home appears and show their latest content.
- There are no scheduled jobs, alarms, wake locks or services.

**Limit:** Android doesn't let a launcher force another app to fetch new data. If Finch is battery-restricted, its own widget may still lag.

Weather comes from Open-Meteo: no key, free for non-commercial use, credit required (shown in settings). Use approximate location, rounded before sending, or a typed city. If znbed is ever sold, this needs a paid plan or another provider.

## Customization

- **Edit mode:** long-press empty space. Drag, resize, restyle, undo. Outside edit mode, nothing can move.
- **Look:** icon packs, imported TTF/OTF fonts, text and icon sizes, spacing, colors, black or wallpaper background.
- **Behavior:** gestures, rail side, haptics, 12/24-hour, units.
- **Technical:** all settings live in one readable JSON file you can export, edit and import. An invalid file is rejected with the reason, and the current setup stays.
- After importing on another phone, Android requires app widgets to be approved again.

## How it is built

**Approaches considered**

| Approach | Trade-off |
|---|---|
| **Kotlin + native Views (chosen)** | Fast start, direct widget hosting, more manual UI code |
| Kotlin + Jetpack Compose | Quicker to write, usually slower to start, widgets need a Views bridge |
| Rust core or UI | Bridge overhead for work that is mostly Android calls; no real gain |

- Android 12 or newer, because exact widget sizing arrived there. Built against Android 17 (API 37).
- Few libraries: AndroidX Core, RecyclerView, ProfileInstaller. No database or network library.
- One activity. Small units: app list, letter rail, widget shelf, own widgets, weather, settings, theme.
- Icons are cached on disk at the size displayed.
- Release builds use R8 and a baseline profile.

**Targets, measured on your phone**

- First useful frame under 300 ms from a cold start
- 95% of frames within 8.3 ms while sliding the rail (120 Hz)
- App under 3 MB
- Zero jobs, alarms, wake locks and services owned by znbed

## Build order

Each step ends with something installed and checked on your phone.

| Step | Delivers | Done when |
|---|---|---|
| 0. Setup | Android SDK, project, repo | An empty app runs as the home app |
| 1. Core | App list, rail, top apps, search | You can use it for a day; 50 rough rail slides open no apps |
| 2. App widgets | Shelf, sizing, stacks, tile styles | Finch and four other widgets resize without scaling, clipping or crashes |
| 3. Own widgets | Clock, weather, battery, alarm, calendar, note | Weather is right after hours idle, offline and reconnecting |
| 4. Customization | Edit mode, undo, themes, icon packs, JSON | Your current look can be recreated; export and import match |
| 5. Tuning | Baseline profile, battery and speed checks | All targets above are met or the misses are reported |

Automated tests cover rail selection, tile fitting, weather age, top-app ranking and settings import. Widgets, gestures and battery are checked on the phone.

**Risks to test early**

- Finch's widget may support few sizes. Try it at the start of step 2.
- Opening the notification shade by swipe relies on an unofficial Android call. If your phone blocks it, that gesture will be removed.
- With gesture navigation, the rail can compete with the back swipe. Your screenshot shows button navigation, so this doesn't affect you now.

## Changes in 0.9

- Dropped the baseline profile: on an emulated phone, compiling the whole app ahead of time didn't make cold start faster, so there was nothing for a profile to gain.
- Dropped ProfileInstaller with it. RecyclerView is the only library added directly.
- Several small activities instead of one: home, settings, the widget picker, and the question Android shows when an app wants to add something to home.
- Leftover widgets are cleaned up after home is on screen, not before. That call took 80 ms.
- Icons are ordinary bitmaps, not hardware ones. On an emulated phone that cut cold start from about 1,300 to 840 ms, the slowest drawing while sliding from about 110 to 7 ms, and memory from 45 to 32 MB. The targets above still need measuring on the S23 Ultra.

## Changes in 0.9.1

- Square tiles: the width follows the height instead of the six columns, because a widget drawn as a square otherwise floats in a wider tile. A widget made for as many cells across as down starts square.
- Calm widgets: gray in the text color, slightly dimmed, with an option to swap light and dark. One switch for all, or per widget.
- Icons have no disc any more. Calm removes the rim and plate some phones draw around every icon. Lines uses Lawnicons, packed to under 1 MB; the app stays under the 3 MB target.
- Tapping the weather opens znbed's own forecast page, which also works offline and links to the phone's weather app.
- A returning connection is tried at once. Before, a failed try blocked the next one for a minute.
- Licence: noncommercial, public source for shared versions, credit.

## Changes in 0.9.2

- Holding an app on home shows its menu; moving before letting go puts the menu away and drags the app. Dropping pins everything above the last pin, so home stays as it was left. Undo brings the old order back.
- The menu names the app, its size and last update, up to four of its own shortcuts, and all actions in one row, so it fits on screen without scrolling.
- Calm and drawn icons start from the icon inside the app, not the one the phone hands out, because phone-wide icon themes change that one. A plate or thin rim is still removed wherever it sits, also from an app's own one-color symbol.
- Settings pages start under the title. Reaching for the lowest control matters less there than pages that look finished.

## Changes in 0.9.3

- Resizing counts from where the drag began, not from where the widget is now, so a widget that lands in another row keeps its height.
- A square sends its neighbor to another row only if that makes it at least 16 dp larger. Otherwise it stops beside it.
