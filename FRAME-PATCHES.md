# Frame patches for Aerial Views

This is upstream [Aerial Views](https://github.com/theothernt/AerialViews) with a few small
changes for the Tabwee wall/table frame. All changes live on the `frame-patches` branch,
on top of an upstream release tag, and every edited spot is marked with `[frame-patch]`.

Fork: https://github.com/DhanwanthParameswar/AerialViews (branch `frame-patches`, the default). Push with `git push fork frame-patches`.

## What's changed

| Patch | Files | Why |
|---|---|---|
| Clock, date and weather stay on screen between clips; only the caption fades with the media | `res/layout/aerial_activity.xml`, `ui/core/ScreenController.kt` | Upstream fades a black curtain (`loading_view`) over the *whole* screen, including overlays. We add a second curtain (`transition_view`) **below** the overlays and use it only for clip changes. `loading_view` still handles the startup screen and blackout mode, so those still cover everything. |
| 12-hour clock without AM/PM | `ui/overlays/ClockOverlay.kt` | Google ambient style ("8:20", not "8:20 PM"). Note: the app's "12 hour" setting now means this. |
| Google Weather icons (full colour) | `services/weather/WeatherIcons.kt`, `ui/overlays/SvgImageView.kt`, `ui/overlays/WeatherNowOverlay.kt`, `res/drawable-nodpi/gw_*.png` | Set 4 (filled) from https://github.com/mrdarrengriffin/google-weather-icons (rights belong to Google; personal use only, don't distribute builds). SVGs rendered to 192 px PNGs with headless Chrome (they use masks/gradients that Android vectors can't do reliably); sources kept in `../docs/google-weather-set4/`. 28 icons: day/night, mostly clear/partly/mostly cloudy, light/normal/heavy rain and snow, sleet, freezing rain, storms, haze, wind, tornado. `SvgImageView` normally tints icons white; patched to leave bitmap icons untinted (shadow kept). `WeatherNowOverlay` icon box sized relative to the temperature text (Google art has no padding): `iconScale` 0.895 / gap 0.13em at text size 44, the same pixel size as 0.82 / 0.12em at size 48. Note: icon size follows the temperature's font size, so if you change the temperature size, rescale `iconScale` to keep the icon unchanged. Upstream's mapping stays below an early `return`. |
| Two-layer Google-style text shadow | `ui/overlays/DualShadow.kt` (new), `onDraw` hooks in `ClockOverlay.kt`, `DateOverlay.kt`, `MetadataOverlay.kt`, `WeatherNowOverlay.kt`; `res/values/styles.xml` (`OverlayText`); `res/layout/overlay_view.xml` + `WeatherNowOverlay` (clipping off) | Upstream: a hard 1px black offset shadow. Now two layers like Google: a tight edge shadow (45% black, 3px blur, 1px drop) for crisp definition on bright scenes, plus a soft ambient glow (30% black, 18px blur). Android text has one shadow, so the glow is drawn into a bounded offscreen layer and the glyph shapes erased from it (DST_OUT), so the fill is never doubled. Parent clipping is off so shadows extend past each text box. Colour icons skip the silhouette shadow. |
| Weather beside the clock (Nest Hub layout) | `ui/core/ScreenController.kt` (`pinWeatherBesideClock`, `alignToClockBaseline`) | Corners are vertical stacks (max 2 items), so weather can't sit next to the clock via settings. When a clock and current weather are both shown, weather is pulled out of its corner and constrained to the clock's right, temperature on the clock's baseline; a bottom caption is vertically centred on the temperature digits. Re-aligned on every layout pass. |
| Taller bottom gradient | `res/layout/overlay_view.xml` (`gradientBottom` 200dp→360dp) | Upstream's scrim was darkest in the empty strip under the text and ~0% at the clock top/date. Now reaches behind the whole text block. Strength is set by the adaptive scrim below. |
| Weather refresh every 15 min; retry after 1 min on failure | `services/weather/WeatherService.kt` | Upstream refreshes every 61 min and, after a failed fetch (e.g. Wi-Fi waking up), waits the full 61 min, leaving weather blank and the caption mis-aligned. ~3k requests/month, well within OpenWeather's free tier. |
| Long captions wrap to 2 balanced lines | `ui/core/ScreenController.kt` (`pinWeatherBesideClock`, `alignToClockBaseline`) | Caption capped at 45% of screen width, max 2 lines (then …), right-aligned, `BREAK_STRATEGY_BALANCED`; the *last* line is centred on the temperature so wrapping grows upward. Set outside the layout pass (setting maxWidth inside `onLayoutChange` didn't re-measure). |
| Date optically aligned to the clock (fixed position) | `ui/core/ScreenController.kt` (`alignDateToClockInk`) | Big digits carry left side-bearing, so the date is indented to where a typical digit's ink starts (reference glyph "0" for the clock, "M" for the date), plus ~0.45% of screen width (Nest Hub). Fixed reference glyphs mean the date never moves when the time or weekday changes. |
| Adaptive scrim (Google-style) | `ui/core/ScreenController.kt` (`startAdaptiveScrim`, `sampleScrim`, `onScrimSample`), `ui/helpers/GradientHelper.kt` (full-strength colours) | Every 1.5 s, PixelCopy samples tiny regions of the video behind each text cluster (mean blended with 90th-percentile brightness). Gradient drawable alpha maps 30% (dark scenes) → 55% (bright); kept light because the two-layer text shadow does most of the legibility work. Built to be imperceptible: on clip changes it measures the new scene while the black curtain still covers it and sets the scrim instantly; mid-clip it smooths samples, ignores changes < 0.03, and eases one change at a time over 3 s. Logs to logcat tag `FrameScrim` only when the strength changes. |
| **Apple-style crossfade (both clips playing)** | `ui/core/ScreenController.kt` (`beginCrossfade`, `runCrossfadeDissolve`, `finishCrossfade`, crossfade branches in `fadeOutCurrentItem`/`fadeInNextItem`/`handleError`/`enterBlackOutMode`/`stop`), `ui/core/VideoPlayerView.kt` (+3 s finish lead), `res/layout/video_view.xml` (`surface_type=texture_view`) | A second (standby) video view is stacked over the first. At a transition the caption fades out, the standby player becomes current and loads the next clip while the old one keeps playing, then the two dissolve over 1.6 s (`CROSSFADE_MS`) and the old player stops (frees its decoder); the new caption fades in after (its text swaps only once the old caption has fully faded; the outgoing caption isn't blanked mid-fade). `videoViewBinding`/`videoPlayer` always mean the current player, so the rest of the app is unchanged; the outgoing player's listener is detached so its end events are ignored. TextureView is required because SurfaceView can't be alpha-faded (scrim sampling reads it via `getBitmap`). Tested on the chip: two 1080p H.264 clips decode at ~27–28 fps each during the overlap (30 alone). Photos fall back to the black curtain. Logs: tag `FrameXfade`. |

Build variant: **`fdroidRelease`**: same app, no Firebase analytics/crash reporting, no Google
Play Services dependency.

## Files that are NOT in git (back these up!)

- `signing/signing.keystore`, `signing/release.properties`, `signing/legacy.properties`:
  the frame's signing key. **Every future build must be signed with this same key** or Android
  won't install it as an update (you'd have to uninstall, losing settings).
- `secrets.properties`: your OpenWeather API key, as `openWeather=YOUR_KEY`.
  Weather won't work without it.

## Updating to a new upstream version

```sh
git fetch --tags origin
git rebase --onto <NEW_TAG> <OLD_TAG> frame-patches   # e.g. --onto 1.8.7 1.8.6
grep -rn "\[frame-patch\]" app/src                     # check each patch survived
./gradlew :app:spotlessApply :app:assembleFdroidRelease
./install-on-frame.sh
```

If the rebase conflicts, it will almost always be in `ScreenController.kt`'s
`fadeOutCurrentItem()` / `fadeInNextItem()`. Re-apply the idea: wherever upstream animates
`loadingView` for an item transition, animate `transitionView` instead, and fade
`MetadataOverlay` out/in alongside it.

## Undo / go back to the official app

```sh
adb -s 192.168.1.60:5555 uninstall com.neilturner.aerialviews
adb -s 192.168.1.60:5555 install aerial-views-<version>.apk   # official GitHub release
```
(Settings are lost on a signature change. The install script keeps a backup on the frame at
`/data/local/tmp/aerial_prefs_*.bak`.)
