# Sticker Launcher

> **Beta.** Expect rough edges and changes between versions.
>
> **Made with help from an LLM.** Coding of this launcher was assisted by a large language model,
> Anthropic's Claude, for help with debugging and development. The code was also written and
> reviewed by a human, its owner, who directed the work and tested it on real devices. No graphics
> or images were generated: the art in the launcher comes from pictures its user picks.

An Android home screen with chunky "sticker" cards, coloured from the wallpaper (Material You).

## What it does

- Home pages: greeting and battery, split-flap clock, weather, now playing, calendar, sticky note, palette, to-do.
- Swipe up: app drawer with search, sums (`12*(3+4)`), a keypad (`calc`) and shortcuts to system screens.
- Swipe down: Android's own notifications and Quick Settings, with the tiles as already arranged.
  A launcher-styled panel (flashlight, volume, brightness, notifications) can be chosen instead.
- Always a light pastel scrapbook look tinted from the wallpaper, also when the phone is in dark mode.
- Camera capsule (optional): see below.
- Hold an empty spot: settings. Google's "Wallpaper & style" is opened for wallpaper and colours.

## Camera capsule

Invisible until something happens or the camera is tapped. It springs out of the camera cutout and
shrinks back into it.

- Short messages: charging, a new track, headphones, ringer and flashlight.
- Notifications as cards, with their buttons, a typed reply and dismiss.
- Music: cover, seek bar and controls.
- Live activities: downloads and progress, timers, calls and directions. Two at once show as a pill
  and a small circle.
- Quick card (hold): brightness, volume and flashlight bars, buttons for notifications, Quick
  Settings, screenshot and lock, up to ten apps or contacts, and barcode cards.
- Gestures: tap, double tap, hold and four swipes, each with a chosen action. On an opened card,
  swipe up to close and sideways for the next card.
- Settings: colour, outline, corners, motion, alignment with the camera, what shows, muted apps.

It is hidden in landscape and while the screen is off. Over the lock screen it shows no
notification text, activities, contacts, apps or cards.

## Battery use

The system draws the wallpaper. The clock follows Android's once-a-minute tick, listened to only
while the home screen is visible. There are no timers, alarms, jobs or wake locks of its own.
Weather is optional and asked for at most once an hour while the home screen is open.

The capsule is driven by system callbacks only. It has no polling or sensor use (including the
proximity sensor). Frames are drawn while it moves; afterwards only a running timer or an open
track position redraws, once a second. It leaves the screen while the display is off and in
landscape.

## Access it can ask for (all optional)

- Notification access: the notification list, the playing track, replies and live activities.
- Accessibility service: only for the capsule, because Android lets no other kind of app window sit
  over the status bar. It requests no accessibility events and cannot read the screen.
- Modify system settings: the brightness slider.
- All files: only to read the wallpaper's colours for the At a Glance strip, if turned on.
- Install apps: only for its own updates, which Android asks you to confirm.
- Internet: the forecast from Open-Meteo (which receives the city name), update checks against
  GitHub, web searches you send to DuckDuckGo, and Home Assistant if you connect it.

## Install and updates

Download the APK from the newest `launcher-v...` release on the
[releases page](https://github.com/Eagle10021/sticker-desk/releases), open it and set Sticker Launcher
as the home app. Needs Android 12 or newer.

The launcher checks those releases once a day on its own; Settings → Updates changes that to every
6 hours, every 3 days, weekly, or only when you tap "Check for updates". Installing is always
confirmed in Android's own window.

## Build

    ./gradlew assembleRelease

`tools/release.sh` builds into `dist/` and prints the `gh release create` command for a new release.
The release build is signed with the owner's local key, so updates only install over a build signed
with the same key.

## Not yet

Work-profile apps, a taskbar-style dock on tablets.
