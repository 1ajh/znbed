# znbed Core Launcher Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** A home app you can use for a day: app list, letter rail, top apps, search. Covers steps 0 and 1 of the design.

**Architecture:** One activity with three modes (home, list, search). Decisions live in plain Kotlin under `logic/` and are unit tested. Android calls live in `data/`; drawing and touch live in `ui/`.

**Tech Stack:** Kotlin, Android Views, AGP 9.5.3, Gradle 9.9.4, RecyclerView 1.4.0. Tests: JUnit 4, Robolectric.

**Spec:** `docs/superpowers/specs/2026-12-24-znbed-design.md`

**Execution:** native, in this session (the user said to go ahead).

## Global Constraints

- Package `app.znbed`; minSdk 31; compileSdk and targetSdk 37.
- No services, jobs, alarms or wake locks. No Compose, WebView, database or network library.
- Only a tap (or the keyboard's Go key in search) opens an app. Lifting off the rail never does.
- List taps are ignored for 150 ms after the rail is released, and while it is held.
- Rail touch width is at least 48dp.
- Up to 8 pinned apps. Home never scrolls.

## Review Focus

1. A pinned app was uninstalled: its row disappears, other pins stay, nothing crashes. (Task 2)
2. Settings file is damaged: it is kept as a `.bad` copy and defaults load. (Task 2)
3. App names with accents, digits, emoji or leading spaces: filed under the right letter or `#`. (Task 1)
4. Second finger taps an app while the rail is held: nothing opens. (Task 4)
5. Home pressed during search or mid-list: returns to home with search cleared. (Task 4)

### Task 1: Pure logic

**Files:** `app/src/main/java/app/znbed/logic/{Sections,RailSelector,Search,TopApps}.kt`, tests of the same names under `app/src/test`.

**Produces:**
- `data class AppEntry(val key: String, val label: String, val iconVersion: String)`
- `fun normalize(s: String): String`, `fun sectionOf(label: String): Char`
- `class RailSelector(margin: Float = 0.3f) { val index: Int; fun start(pos, count): Int; fun move(pos, locked): Int }`; `pos` is in letter units
- `fun search(apps, query, score: (String) -> Double): List<AppEntry>`
- `data class Usage(val score: Double, val at: Long)`, `Usage.decayed(now)`, `Usage?.plusLaunch(now)`; 14-day half-life
- `fun topApps(pins, auto, installed): List<String>`, `fun pickAuto(pins, usage, defaults, installed, now, target = 6): List<String>`

- [x] Tests: `Éclair` files under `E`; `1Password`, emoji and blank under `#`; `" zoom"` under `Z`
- [x] Tests: from letter 3, position 4.2 stays on 3 and 4.31 moves to 4; locked never changes; far jumps land exactly; out-of-range clamps
- [x] Tests: search order is prefix, word start, initials, contains; ties go to the most used
- [x] Tests: uninstalled pins are skipped; pins keep order; at most 8; auto never repeats a pin
- [x] Implement, run `gradlew testDebugUnitTest`, commit

### Task 2: Settings and app source

**Files:** `data/{Config,ConfigStore,AppSource,IconStore}.kt`

**Produces:**
- `Config(pins, hidden, names, usage, auto, autoAt)` with `toJson()` and `Config.fromJson(String)`
- `ConfigStore(dir: File)`: `load()`, `save(Config)`; atomic write; a damaged file becomes `config.bad.json`
- `AppSource`: cached app list for the first frame, then a background refresh; package change callback only while visible
- `IconStore`: icons at displayed size, memory then disk then system

- [x] Tests: config round trip; damaged file is kept and defaults load; unknown fields are ignored
- [x] Implement, test, commit

### Task 3: Rail and rows

**Files:** `ui/{LetterRailView,AppListAdapter}.kt`

**Produces:** `LetterRailView.letters`, `onLetter: (Char) -> Unit`, `onRelease: () -> Unit`, `isHeld`; adapter with letter headers and `positionOf(Char)`.

- [x] Touches outside the strip pass through; preview is drawn beside the finger; one haptic tick per letter change; sliding inward locks
- [x] Implement, commit

### Task 4: Home activity

**Files:** `ui/{HomeActivity,HomeRoot,AppMenu}.kt`, manifest, resources.

- [x] Modes and gestures: swipe up searches, swipe down opens notifications, back and home return to home
- [x] App menu: app shortcuts, pin, rename, hide, info, uninstall; pin, rename and hide offer undo
- [x] Long-press empty home: set as home app, hidden apps
- [x] Robolectric tests: 50 random rail slides start no activity; taps within 150 ms and during a hold do nothing; a later tap opens; home clears search
- [x] Build debug and release, check the release manifest for services, commit

### Task 5: On the phone

- [ ] Install, set as home, measure cold start, try the rail and search
