# Living Gradients

An Android live wallpaper of slow-moving gradients. Pick a color scheme, a shape and a surface, or tap Shuffle.

![Six of the wallpaper's gradients](docs/screenshots.jpg)

## Features

- **Color:** 17 schemes. Six of them (Poster, Iris, Kingfisher, Poppy, Hydrangea and Honey) have a light, paper-colored background. The background and all four colors can be edited.
- **Shape:** linear, radial, mesh, ribbon, plume, orb, cascade or swirl, with size and speed.
- **Surface:** ribbed glass, smoke, liquid metal, halftone, dither, pixel, thread, grain, silk or clean, with pattern size and texture strength.
- **Shuffle and Undo:** Shuffle picks a new combination, and turns the first four color schemes to a random hue. Undo goes back up to 30 shuffles.
- **Home screen:** the gradient shifts as you swipe between pages, and system theming can follow its colors.
- **Battery use:** drawing stops when the wallpaper is hidden or its speed is 0, and slows down in Battery Saver.

The app needs no special permissions and doesn't use the internet.

## Build it

You need Android Studio Rabbit 2 (2026.2.2) or later, Android SDK Platform 35 and JDK 17 or later. The app runs on Android 8.0 (API 26) or later with OpenGL ES 3.0.

1. In Android Studio, choose **Open** and select the folder that contains `settings.gradle`.
2. Wait for the Gradle sync to finish.
3. Connect a phone or start an emulator, then click **Run**.

Or from the command line: `./gradlew installDebug`

## Project structure

Kotlin files are in `app/src/main/kotlin/com/livinggradients/wallpaper`.

| File | Purpose |
| --- | --- |
| `GradientWallpaper.kt` | The live wallpaper service |
| `SettingsActivity.kt`, `RoundedPicture.kt` | The control screen |
| `GradientThread.kt` | Animation, frame rate, fades and swipes |
| `GradientRenderer.kt` | OpenGL drawing |
| `Style.kt` | The settings, color schemes and Shuffle |
| `OkLab.kt` | Color math |
| `PageTracker.kt` | Follows home-screen swipes |

All the artwork is one shader, `app/src/main/assets/gradient.frag`. Each shape and surface is its own `#if` section.

## Customize it

- **Add a surface:** add a section before `clean` in `gradient.frag`, add its name in the same place in `strings.xml`, and raise `SURFACES` and `CLEAN` in `Style.kt`.
- **Add a color scheme:** add its five colors to the end of `families` in `Style.kt`, background first, and its name to the end of `families` in `strings.xml`.
- **Trade sharpness for battery life:** lower `MAX_SHORT_SIDE` in `GradientRenderer.kt`, or `FPS` in `GradientThread.kt`.

Release builds are signed with the debug key. Set up your own signing key before publishing.

## Credits

The color, shape and surface options and the first four color schemes follow [Gradient styles](https://www.sujin.tech/prompts/gradients) by Sujin K. The shaders and app code were written separately.

## License

Released under the [MIT License](LICENSE).
