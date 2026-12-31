# Flat Clock 3D 3.7

[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](https://play.google.com/store/apps/details?id=fr.julienweb.horloge "Android 12+: Flat Clock 3D on Google Play")
[![Kotlin 2.1](https://img.shields.io/badge/Kotlin-2.1-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org "Kotlin 2.1: official site of the language")
[![Build](https://github.com/molokoloco/flat-clock-3d/actions/workflows/build.yml/badge.svg)](https://github.com/molokoloco/flat-clock-3d/actions/workflows/build.yml "Build: GitHub Actions runs of this repository")
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE "License: MIT, full text")
[![Made by JulienWeb.fr](https://img.shields.io/badge/made%20by-JulienWeb.fr-5A4095)](https://julienweb.fr "Made by JulienWeb.fr: the author's website")

[Version française](README.fr.md "Version française: this page in French")

![Three watches drawn by the app: Station, 2013 and Classic](images/flat-clock-3d.jpg "Station, 2013 and Classic, drawn by the engine of the app")

> **A 3D clock that tilts with your phone.** Live wallpaper and home screen widgets for Android, in plain Kotlin,
> without OpenGL, third-party libraries or permissions.

> **Article on JulienWeb.fr (in French)**: [julienweb.fr/flat-clock-3d](https://julienweb.fr/flat-clock-3d/ "julienweb.fr/flat-clock-3d: the story of the app, in French")

| | |
|---|---|
| **Live wallpaper** | The watch follows the tilt of the phone, on the home screen, the lock screen or both |
| **Widgets** | One per model, each with its own settings, plus one that copies the animated watch. The second hand moves. |
| **Six models** | 2013, Julien, Black and white, Station, Classic, Minimal |
| **Settings** | Dial color, digits, 12 or 24 hours, five fonts, hands, second hand, date, glass, shine, strength of the 3D motion |
| **Placement** | One position, one size and one background image per screen, set with your fingers in a preview |
| **Saved watches** | Keep your settings under a name, export them to a file, import them on another phone |
| **Privacy** | No permission, no Internet access, no ads, no tracker ([privacy policy](https://julienweb.fr/demo/horloge-3d-android-d1b7sd/confidentialite/ "Privacy policy: page on julienweb.fr, in French")) |

**Stack**: Kotlin · XML views · Android Canvas · no AndroidX · Gradle 8 · `minSdk` 31 · `targetSdk` 36

The interface of the app and the comments in the code are in French.

---

### Install

**[Flat Clock 3D on Google Play](https://play.google.com/store/apps/details?id=fr.julienweb.horloge "Flat Clock 3D on Google Play: install the app")**, free, Android 12 or later.

Version 3.7, the one in this repository, was released on December 31, 2026. The signed APK of every version since 2.1
is in the [releases](https://github.com/molokoloco/flat-clock-3d/releases "Releases: signed APK of each version on GitHub"); Google Play gets each new version after
a review by Google.

Then follow the [step-by-step tutorial](https://julienweb.fr/demo/horloge-3d-android-d1b7sd/tutoriel/ "Step-by-step tutorial: page on julienweb.fr, in French, with screenshots") (in French, with screenshots). In short:

1. **Quickest**: long-press an empty spot of the home screen, **Widgets**, **Flat Clock 3D**, choose a model.
2. **In 3D**: open the app and set the live wallpaper on the home screen, the lock screen or both.
3. Lay the invisible widget over the animated watch: a tap there opens your alarms.

---

### Screenshots

The six models, drawn by the engine of the app:

![The six models: 2013, Julien, Black and white, Station, Classic, Minimal](images/models.jpg "The six models")

The same watch, phone facing you, then tilted:

![The 2013 watch facing the viewer, then tilted](images/tilt.jpg "Facing you, then tilted")

Settings and tutorial:

![Models, dial settings and tutorial](images/settings.jpg "Models, dial settings and tutorial")

Video:

[![Flat Clock 3D on YouTube](images/youtube.jpg)](https://www.youtube.com/watch?v=i0Cu_cX1sX8 "Flat Clock 3D on YouTube: watch the video")

---

### Build

You need JDK 17 and the Android SDK (platform 36). Android Studio is optional.

```bash
git clone https://github.com/molokoloco/flat-clock-3d.git
cd flat-clock-3d
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

If Gradle cannot find the SDK, set `ANDROID_HOME`, or create a `local.properties` file at the root:

```properties
sdk.dir=/path/to/Android/Sdk
# Optional: send the build folders elsewhere, useful when the project sits in a synchronized folder
build.root=/path/to/builds
```

**Release build.** `./gradlew assembleRelease` gives an unsigned APK. To sign it with your own key, create
`signing/keystore.properties` with `storeFile` (a file of the `signing/` folder), `storePassword`, `keyAlias` and
`keyPassword`. Git ignores that folder.

An APK you build is not signed with the key used on Google Play: uninstall the Google Play version first. If you
publish your own version, change the name, the icon and the `applicationId` (see [License](#license "License: section of this page") below).

---

### Project structure

```
app/src/main/java/fr/julienweb/horloge/
  MainActivity.kt        settings screen
  GuideActivity.kt       in-app tutorial
  ClockStyle.kt          the watch: settings, six models, position on each screen
  wallpaper/
    FlatClockRenderer.kt the 3D engine: shadow, edge, dial, glass
    M4.kt                4x4 matrices that follow the CSS transform functions
    TiltModel.kt         from gravity to the angle of the watch, without Android code
    TiltTracker.kt       accelerometer
    FlatClockWallpaperService.kt   live wallpaper: frames, screens, wake-up
  widget3d/              home screen widgets
  settings/              live preview, saved watches, phone wallpapers
app/src/debug/           test tools: still frames, films and motion checks
tools/                   scripts that draw the icon, the hands and the widget previews
licenses/                licenses of the fonts and of the alarm icon
```

---

### How the 3D works

The app is a port of [flatClock3d](https://github.com/molokoloco/flatClock3d "flatClock3d: the 2013 original on GitHub"), a jQuery and CSS3 clock from 2013. It has no 3D scene and no mesh: a few flat layers,
placed in space as CSS would place them.

**1. CSS matrices, in Kotlin.** `M4` rewrites `translate3d`, `rotateX`, `rotateY`, `scale` and `perspective` as 4x4
matrices. Dimensions stay in the CSS pixels of the original: a 260 px dial seen from 700 px.

**2. One homography per layer.** A flat layer seen in perspective is a quadrilateral. The engine projects its four
corners, `Matrix.setPolyToPoly` finds the matching matrix, and `Canvas.drawBitmap` does the rest. For a plane, the
result is exact.

```kotlin
private fun rotator(rx: Double, ry: Double) =
    M4.mul(perspective(), M4.around(HALF, HALF, M4.mul(M4.rx(rx), M4.ry(ry))))
```

**3. Four layers, back to front.** The shadow, 400 px behind the dial. The edge of the watch, made of 50 facets: those
that face away are skipped. The dial. The glass, 1 px in front, whose reflection slides as the watch turns.

**4. A dial painted once per second.** Digits, hands and date go into a bitmap. While the watch moves, only the
matrices change.

**5. A damped spring.** `TiltModel` smooths the gravity read from the accelerometer and lets a spring
catch up with it. At 100% strength, the watch takes 60% of the tilt of the phone and stops at 20°. At 200%, it
amplifies the tilt 1.5 times and stops at 29°. Then the watch slowly comes back to face you, whatever
way you hold the phone.

**6. Drawing as little as possible.** Wallpaper hidden: the sensor is off and no frame is drawn. Watch at rest: one
frame per second. Watch in motion: one per screen refresh. A 0.4° dead zone keeps the noise of the
sensor from running the animation forever.

Widgets cannot run an animation. They use the same engine to draw a still watch, and Android's own `AnalogClock` turns
the hands, second hand included.

---

### Troubleshooting

| Problem | Solution |
|---|---|
| The live wallpaper is missing from the wallpaper settings (Xiaomi, Redmi, POCO) | HyperOS does not list the live wallpapers of other apps: use the button in Flat Clock 3D |
| The watch does not move | Check the strength of the 3D motion in the settings: at 0, the sensor is off. Widgets never tilt. |
| `SDK location not found` | Set `ANDROID_HOME` or `sdk.dir`, see [Build](#build "Build: section of this page") |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Uninstall the Google Play version: the signing key is different |
| `Unable to delete directory` during a build | The project sits in a synchronized folder: set `build.root` |

---

### Versions

Each version since 2.1 has its commit and its tag (`v2.1` to `v3.7`). Details in [CHANGELOG.md](CHANGELOG.md "CHANGELOG.md: what changed in each version, in French")
(in French).

Bugs and ideas are welcome in the [issues](https://github.com/molokoloco/flat-clock-3d/issues "Issues of this repository"), in English or in French.

---

### License

The code is under the [MIT License](LICENSE "MIT License: full text"). It does **not** cover the names Flat Clock 3D and JulienWeb, the
icon of the app, or the images and screenshots. The fonts are under the SIL Open Font License, one icon under Apache 2.0. Details in
[NOTICE.md](NOTICE.md "NOTICE.md: what the MIT license does not cover").

---

### Author

**Julien Guézennec**, freelance web developer since 1998, AI consultant, Pantin (93), France.
**France Num** certified Activator.

[JulienWeb.fr](https://julienweb.fr "JulienWeb.fr: the author's website") builds WordPress sites, online stores and custom tools, and handles local SEO, online ads and digital training
for craftsmen, freelancers and small businesses.

Need an Android app or a custom tool? [julienweb.fr/contact](https://julienweb.fr/contact "julienweb.fr/contact: write to Julien")

Also on GitHub: [Lead Scraper Pro](https://github.com/molokoloco/lead-scraper-pro "Lead Scraper Pro: B2B prospecting tool on GitHub") · [flatClock3d, the 2013 original](https://github.com/molokoloco/flatClock3d "flatClock3d, the 2013 original on GitHub")

---

<sub>Made in Pantin (93) · © 2026 Julien Guézennec, JulienWeb.fr</sub>
