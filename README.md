# Fast Voice

A minimalist Android voice recorder (≈55 KB). One screen: a big record button, a timer,
pause/resume, and your recordings underneath — tap to play inline, long-press to rename,
share or delete.

- Records **AAC in .m4a** (48 kHz, mono, 128 kbps), named by date and time, e.g.
  `2026-11-27 17.35.m4a`.
- Saves through MediaStore into **`Recordings/Fast Voice/`** (`Music/Fast Voice/` on
  Android 11), so file managers and [Recent Files](https://github.com/binhphuong-ab/recent-files)
  see each recording the moment it's saved. While recording, the entry stays pending and
  hidden; cancel or failure removes it.
- Keeps recording with the screen off: a microphone foreground service with an ongoing
  notification (pause/resume, stop & save).
- Opens audio from other apps (`ACTION_VIEW`, `audio/*`) in a small floating player —
  Recent Files sends audio taps here.

Call recording isn't possible: Android reserves the call audio source for system apps.

## Build

No Gradle, no AndroidX — plain Java compiled straight with the SDK tools:

```bash
./build.sh              # build and install on the connected phone
./build.sh --no-install
```

Needs the Android SDK (build-tools 35, platform android-35), JDK 17 and `adb`.
