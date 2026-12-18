# TabletWarmer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a locally-controlled Android tablet warmer APK (`TabletWarmer.apk`) that warms the chassis evenly up to a configurable target (16.0°C–26.0°C, default 20.0°C), supports optional Open-Meteo weather auto-adjustment, offers both non-root and optional Root SoC thermal protection, and can be started/stopped from Android's Control Center (`TileService`).

**Architecture:** Pure-Kotlin domain logic (`WarmingPolicy`, `ThermalZoneParser`, `WeatherRepository`) is decoupled from Android framework services and unit-tested on JVM. `WarmerService` runs as a `ForegroundService` (`specialUse`) with `PARTIAL_WAKE_LOCK`, coordinating `ThermalMonitor` (battery temp + optional Root/sysfs SoC temp) and `HeatingEngine` (duty-cycled multi-thread CPU + offscreen EGL GPU load), publishing state via `WarmerStateBus` to both `MainActivity` and `WarmerTileService`.

**Tech Stack:** Kotlin, Android SDK (`d:\Andriod Studio`, `android-37.0` / `build-tools 36.0.0`), Gradle Wrapper, JUnit 4, `org.json`, OpenGL ES 2.0 / EGL14, `TileService`.

**Spec:** [2026-12-18-tablet-warmer-design.md](file:///d:/Google/TabletWarmer/docs/superpowers/specs/2026-12-18-tablet-warmer-design.md)

## Global Constraints

- Target temperature range: `16.0°C` to `26.0°C`, step `0.5°C`, default `20.0°C`.
- Stop condition: `batteryTempC >= targetTempC` OR `batteryPct <= 15` (low battery protection).
- Non-root mode MUST NOT invoke `su` or trigger Root permission prompts; default `useRootThermal = false`.
- Root mode (opt-in) caps SoC temperature at `55.0°C` (drops duty cycle to cooldown when `socTempC >= 55.0`).
- Sub-5°C soft start: when `batteryTempC < 5.0` and `elapsedWarmingMs < 20_000L`, cap duty cycle at `0.40`.
- Weather mapping: `clamp(24.0 - ambientC * 0.4, 16.0, 26.0)` rounded to nearest `0.5°C`; offline/denied location falls back to manual target without blocking warming.
- SDK path: `d:\Andriod Studio` via `local.properties`.

## Review Focus

- **Already at or above target on start:** Starting when `batteryTempC >= targetTempC` must immediately report `TARGET_REACHED` and stop without spinning CPU/GPU threads. (Pinned in Task 2 `WarmingPolicyTest`)
- **Non-root mode never invokes `su`:** When `useRootThermal = false`, `ThermalMonitor` must never spawn `su` or prompt Magisk/KernelSU. (Pinned in Task 2 `WarmingPolicyTest` & Task 4 `ThermalMonitor`)
- **Offline / malformed weather JSON:** Network timeout, HTTP error, or missing `temperature_2m` must return `null` without crashing and keep manual target active. (Pinned in Task 3 `WeatherRepositoryTest`)
- **Sub-zero / extreme cold battery & thermal zone unit scaling:** `thermal_zone*/temp` values in millidegrees (`55000`) vs degrees (`55`) and negative ambient temps (`-10.0`) must parse and clamp accurately. (Pinned in Task 2 `ThermalZoneParserTest` & `WarmingPolicyTest`)
- **Control Center tile toggle while app is closed:** Tapping `WarmerTileService` when `MainActivity` is not running must start/stop `WarmerService` cleanly and update tile label/state. (Pinned in Task 5 `WarmerTileService`)

---

### Task 1: Project Scaffolding & Gradle Build Setup

**Files:**
- Create: `d:\Google\TabletWarmer\settings.gradle.kts`
- Create: `d:\Google\TabletWarmer\build.gradle.kts`
- Create: `d:\Google\TabletWarmer\gradle.properties`
- Create: `d:\Google\TabletWarmer\local.properties`
- Create: `d:\Google\TabletWarmer\app\build.gradle.kts`
- Create: `d:\Google\TabletWarmer\app\src\main\AndroidManifest.xml`
- Create: `d:\Google\TabletWarmer\app\src\test\java\com\tabletwarmer\SanityTest.kt`

**Interfaces:**
- Produces: Buildable Android Gradle project targeting `compileSdk` from `d:\Andriod Studio`, `minSdk = 26`, `targetSdk = 35`, with JUnit4 unit test runner.

- [ ] **Step 1: Bootstrap Gradle wrapper and project config files**
  Create `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `local.properties` (`sdk.dir=d:\\Andriod Studio`), and `app/build.gradle.kts` (Kotlin Android + `junit:junit:4.13.2`). Ensure Gradle wrapper (`gradlew.bat`) is generated/installed.

- [ ] **Step 2: Create minimal `AndroidManifest.xml` and `SanityTest.kt`**
  Declare package `com.tabletwarmer`, permissions (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, `INTERNET`, `ACCESS_COARSE_LOCATION`), and a trivial `SanityTest` asserting `1 + 1 == 2`.

- [ ] **Step 3: Run unit test to verify Gradle + SDK + JDK25 toolchain works**
  Run: `.\gradlew.bat testDebugUnitTest`
  Expected: `BUILD SUCCESSFUL` with 1 test passing.

---

### Task 2: WarmingPolicy & ThermalZoneParser (Domain Logic + TDD)

**Files:**
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\core\WarmingPolicy.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\core\ThermalZoneParser.kt`
- Test: `d:\Google\TabletWarmer\app\src\test\java\com\tabletwarmer\core\WarmingPolicyTest.kt`
- Test: `d:\Google\TabletWarmer\app\src\test\java\com\tabletwarmer\core\ThermalZoneParserTest.kt`

**Interfaces:**
- Produces:
  - `enum class StopReason { NONE, TARGET_REACHED, LOW_BATTERY }`
  - `data class SafetyDecision(val stopReason: StopReason, val dutyCycle: Double, val isCoolingDown: Boolean, val isSoftStart: Boolean)`
  - `object WarmingPolicy { fun clampTargetCelsius(value: Double): Double; fun computeWeatherTargetCelsius(ambientCelsius: Double): Double; fun evaluateSafetyDecision(batteryTempC: Double, targetTempC: Double, batteryPct: Int, lowBatteryCutoffPct: Int, socTempC: Double?, useRootThermal: Boolean, elapsedWarmingMs: Long, cycleElapsedMs: Long): SafetyDecision }`
  - `object ThermalZoneParser { fun parseTempCelsius(raw: String): Double?; fun isRelevantZoneType(type: String): Boolean }`

- [ ] **Step 1: Write failing tests in `WarmingPolicyTest.kt` and `ThermalZoneParserTest.kt`**
  Test:
  - `computeWeatherTargetCelsius`: `-10.0 -> 26.0`, `0.0 -> 24.0`, `10.0 -> 20.0`, `25.0 -> 16.0`, `5.0 -> 22.0`
  - `clampTargetCelsius`: `12.0 -> 16.0`, `20.3 -> 20.5`, `30.0 -> 26.0`
  - `evaluateSafetyDecision`: stops with `TARGET_REACHED` when `batteryTempC >= targetTempC`; stops with `LOW_BATTERY` when `batteryPct <= 15`; soft-starts at `0.40` when `batteryTempC < 5.0` and `elapsedWarmingMs < 20_000L`; non-root mode pulses `0.65` during work window and `0.0` during 3s rest window of 13s cycle; root mode runs `0.90` when `socTempC < 55.0` and cools down (`0.25`, `isCoolingDown = true`) when `socTempC >= 55.0`.
  - `ThermalZoneParserTest`: `"45200\n" -> 45.2`, `"45" -> 45.0`, `"-5000" -> -5.0`, `"abc" -> null`, `"999999" -> null`, `isRelevantZoneType("cpu-0-0") == true`, `isRelevantZoneType("battery") == false`.

- [ ] **Step 2: Run tests to verify they fail**
  Run: `.\gradlew.bat testDebugUnitTest --tests "com.tabletwarmer.core.*"`
  Expected: FAIL (unresolved symbols).

- [ ] **Step 3: Implement `WarmingPolicy.kt` and `ThermalZoneParser.kt`**
  Implement exact formulas, clamping, pulse duty cycle (`10_000ms` work / `3_000ms` rest for non-root), soft-start, and thermal zone parsing.

- [ ] **Step 4: Run tests to verify they pass**
  Run: `.\gradlew.bat testDebugUnitTest --tests "com.tabletwarmer.core.*"`
  Expected: PASS (all tests green).

---

### Task 3: WeatherRepository & WarmerPrefs (Open-Meteo + Preferences + TDD)

**Files:**
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\weather\WeatherRepository.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\core\WarmerPrefs.kt`
- Test: `d:\Google\TabletWarmer\app\src\test\java\com\tabletwarmer\weather\WeatherRepositoryTest.kt`

**Interfaces:**
- Produces:
  - `object WeatherParser { fun parseCurrentTempCelsius(json: String): Double? }`
  - `class WeatherRepository { suspend fun fetchCurrentTempCelsius(lat: Double, lon: Double): Double? }`
  - `class WarmerPrefs(context: Context)` with properties `manualTargetC: Double` (default `20.0`), `autoWeatherEnabled: Boolean` (default `true`), `useRootThermal: Boolean` (default `false`), `lowBatteryCutoffPct: Int` (default `15`), `lastWeatherAmbientC: Double?`, `effectiveTargetC(): Double`.

- [ ] **Step 1: Write failing test in `WeatherRepositoryTest.kt`**
  Test `WeatherParser.parseCurrentTempCelsius`:
  - Valid Open-Meteo JSON `{"current":{"temperature_2m":6.4}}` returns `6.4`
  - Malformed JSON `"{bad"` returns `null`
  - Missing field `{"current":{}}` returns `null`

- [ ] **Step 2: Run test to verify it fails**
  Run: `.\gradlew.bat testDebugUnitTest --tests "com.tabletwarmer.weather.*"`
  Expected: FAIL.

- [ ] **Step 3: Implement `WeatherRepository.kt` and `WarmerPrefs.kt`**
  `WeatherParser` uses `org.json.JSONObject`; `WeatherRepository` fetches `https://api.open-meteo.com/v1/forecast?latitude=...&longitude=...&current=temperature_2m` with 5s timeouts and catches all exceptions returning `null`. `WarmerPrefs` stores settings in `SharedPreferences` and computes `effectiveTargetC()` via `WarmingPolicy`.

- [ ] **Step 4: Run tests to verify they pass**
  Run: `.\gradlew.bat testDebugUnitTest`
  Expected: PASS.

---

### Task 4: ThermalMonitor, HeatingEngine & WarmerService

**Files:**
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\thermal\ThermalMonitor.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\engine\HeatingEngine.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\service\WarmerStateBus.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\service\WarmerService.kt`

**Interfaces:**
- Consumes: `WarmingPolicy`, `ThermalZoneParser`, `WarmerPrefs`.
- Produces:
  - `data class WarmerSnapshot(val isRunning: Boolean, val batteryTempC: Double, val socTempC: Double?, val batteryPct: Int, val targetTempC: Double, val dutyCycle: Double, val isCoolingDown: Boolean, val isSoftStart: Boolean, val stopReason: StopReason, val usingRoot: Boolean)`
  - `object WarmerStateBus { val state: StateFlow<WarmerSnapshot>; fun update(snapshot: WarmerSnapshot) }`
  - `class WarmerService : Service()` with companion `ACTION_START`, `ACTION_STOP`, `ACTION_TOGGLE`, `start(context)`, `stop(context)`, `toggle(context)`.

- [ ] **Step 1: Implement `ThermalMonitor.kt`**
  Read battery temperature & level from `Intent.ACTION_BATTERY_CHANGED`. For SoC temperature: if `useRootThermal == false`, only attempt direct `File("/sys/class/thermal/...").readText()` silently (never invoke `su`); if `useRootThermal == true`, run a single lightweight `su -c` shell command reading `thermal_zone*/type` and `temp` and parse via `ThermalZoneParser`.

- [ ] **Step 2: Implement `HeatingEngine.kt`**
  Manage `maxOf(2, Runtime.getRuntime().availableProcessors() - 1)` CPU worker threads doing duty-cycled floating-point math (`sin`/`cos`/`sqrt` accumulator) + 1 offscreen EGL14 OpenGL ES 2.0 thread rendering a lightweight 256×256 fragment shader (`glFinish` paced by duty cycle) with graceful fallback to CPU-only if EGL init fails. `setDutyCycle(Double)` updates atomic duty cycle; `stop()` joins/terminates all threads cleanly.

- [ ] **Step 3: Implement `WarmerStateBus.kt` and `WarmerService.kt`**
  Create notification channel (`warmer_channel`), start foreground (`FOREGROUND_SERVICE_TYPE_SPECIAL_USE`), acquire `PARTIAL_WAKE_LOCK` (max 30-min safety timeout), poll every 1s using `WarmingPolicy.evaluateSafetyDecision`, update notification & `WarmerStateBus`, and self-stop cleanly when `stopReason != NONE` or `ACTION_STOP` is received.

- [ ] **Step 4: Compile check**
  Run: `.\gradlew.bat compileDebugKotlin testDebugUnitTest`
  Expected: `BUILD SUCCESSFUL`.

---

### Task 5: Control Center Tile, MainActivity UI & Final APK Build

**Files:**
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\tile\WarmerTileService.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\java\com\tabletwarmer\ui\MainActivity.kt`
- Create: `d:\Google\TabletWarmer\app\src\main\res\layout\activity_main.xml`
- Create: `d:\Google\TabletWarmer\app\src\main\res\drawable\ic_warmer_tile.xml`
- Create: `d:\Google\TabletWarmer\app\src\main\res\values\strings.xml`
- Modify: `d:\Google\TabletWarmer\app\src\main\AndroidManifest.xml` (register `MainActivity`, `WarmerService`, `WarmerTileService`)

**Interfaces:**
- Consumes: `WarmerService`, `WarmerStateBus`, `WarmerPrefs`, `WeatherRepository`.
- Produces: Installable APK at `d:\Google\TabletWarmer\TabletWarmer.apk`.

- [ ] **Step 1: Implement `WarmerTileService.kt` & vector icon `ic_warmer_tile.xml`**
  Implement `onStartListening()`, `onClick()`, and `onStopListening()`. Tapping toggles `WarmerService`; `qsTile` reflects `Tile.STATE_ACTIVE` / `Tile.STATE_INACTIVE` and subtitle `18.5°C → 20.0°C` (or `已达标`).

- [ ] **Step 2: Implement `MainActivity.kt` & `activity_main.xml`**
  Clean single-screen UI:
  - Status card: Battery temp, SoC temp (or "免Root脉冲控温"), Battery %, current target temp, status badge.
  - Target slider: `16.0°C` to `26.0°C` (step `0.5°C`, default `20.0°C`).
  - Weather switch: "天气自动调温" + refresh button + ambient temp display (requests `ACCESS_COARSE_LOCATION` if needed, falls back gracefully if denied).
  - Protection switch: "使用 Root 监控 SoC 温度" (default OFF = non-root mode).
  - Primary Start/Stop button + tip on adding the Control Center Quick Settings tile.

- [ ] **Step 3: Register components in `AndroidManifest.xml`**
  Add `MainActivity` (`LAUNCHER`), `WarmerService` (`foregroundServiceType="specialUse"`), `WarmerTileService` (`BIND_QUICK_SETTINGS_TILE` + `ACTION_QS_TILE`).

- [ ] **Step 4: Run full unit tests and build APK**
  Run: `.\gradlew.bat testDebugUnitTest assembleDebug`
  Copy `app\build\outputs\apk\debug\app-debug.apk` to `d:\Google\TabletWarmer\TabletWarmer.apk`.
  Verify APK exists and is non-empty, and all unit tests pass.
