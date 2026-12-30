# Quest Live

A sideloaded Android app for Meta Quest 2 / 3 / 3S that captures the
headset's screen + microphone and publishes it over RTMP to Twitch,
YouTube, and/or TikTok -- individually, or all three at once.

## What this actually captures

It captures whatever is on the headset's 2D display mirror (the same
feed Meta's own casting uses) -- not a stereo VR render. That's the
right thing to send to flat platforms like these three anyway.

**Audio** defaults to the microphone. Check "Capture in-headset audio"
to instead grab the audio other apps/games are playing (Android's
`AudioPlaybackCaptureConfiguration`, API 29+ -- already covered by this
project's `minSdk 29`). Two things worth knowing:
- Some audio Android won't let you capture this way at all, regardless
  of device: anything with `USAGE_VOICE_COMMUNICATION` (calls) or
  content whose app opted out of capture.
- There are scattered reports in RootEncoder's own issue tracker of
  internal audio coming through as silence on certain devices even
  though everything reports success. If that happens to you, it's a
  known rough edge in this area of Android/the library, not a sign
  your setup is wrong -- the mic option is the reliable fallback.

**Overlay text**: whatever you type in "Overlay text" gets burned into
the bottom of the outgoing video, and updates live on any stream
that's already running (no restart needed) as you keep typing. It's
plain white text with no background box -- ask if you want a
background, different position, or per-destination text instead of
one shared caption.

## Before you build

1. Install **Android Studio** (Hedgehog or newer) with JDK 17.
2. Open this folder as a project and let Gradle sync -- it needs internet
   to pull dependencies from Google's/Maven's repos and from JitPack
   (where the RTMP library lives).

### If `RtmpDisplay` or `ConnectCheckerRtmp` won't resolve

This project pins the RTMP library ("RootEncoder", formerly
`rtmp-rtsp-stream-client-java`) at version `2.4.4` in `app/build.gradle`
for a stable, well-documented API. That library's internal package paths
have shifted across releases, so if the two imports at the top of
`MainActivity.kt` show as unresolved: delete those two import lines, keep
typing the plain class names (`RtmpDisplay`, `ConnectCheckerRtmp`) where
they're used, and let Android Studio's **Alt+Enter -> Import class**
pick whatever package the resolved version actually put them in.

## Put the Quest in Developer Mode and sideload

1. On your phone's Meta Horizon app: Menu -> Devices -> your headset ->
   Developer Mode -> toggle on (you need a Meta developer account,
   free, created at developers.meta.com).
2. Connect the Quest to your computer by USB (or `adb connect` over
   Wi-Fi), accept the "Allow USB debugging" prompt in the headset.
3. In Android Studio: Run -> Run 'app' with the Quest selected as the
   device. Or build an APK (Build -> Build APK(s)) and install it with
   `adb install app-debug.apk`.
4. Look for "Quest Live" in the headset's app library under
   Unknown Sources. If it doesn't show up there, launch it directly:
   `adb shell am start -n com.example.questmultistream/.MainActivity`

## Getting each platform's RTMP server + stream key

- **Twitch**: Creator Dashboard -> Settings -> Stream -> "Primary Stream
  key". Server defaults to `rtmp://live.twitch.tv/app`, already filled in.
- **YouTube**: YouTube Studio -> Go Live -> Stream tab -> stream key.
  Server defaults to `rtmp://a.rtmp.youtube.com/live2`, already filled in.
- **TikTok**: only works if your account has **LIVE access** (TikTok
  requires this before it'll hand out RTMP credentials at all --
  typically 18+, a follower threshold, and good account standing, and
  it varies by region). In the TikTok app: Profile -> menu -> Creator
  tools -> LIVE Studio (or "Go Live" -> PC/encoder option) to get a
  one-time server URL and key. There's no stable default server to
  pre-fill because TikTok issues it per session.

## Performance note

Three simultaneous screen encodes plus three RTMP uploads is real CPU,
GPU, and radio load on a mobile headset chipset -- expect it to run
warm and drain the battery faster than normal. If that's a problem,
either stream to one or two platforms at a time, or look at a
multistreaming relay service (Restream, Castr, etc.): you'd encode once
from the headset to the relay's RTMP ingest, and it fans out to all
three platforms server-side. This app already supports that with zero
code changes -- just point any one of the three destination fields at
the relay's server URL and key.

## Each "Go Live" press shows a system permission dialog

Android's screen-capture consent can't be silently reused across
multiple simultaneous streams, so "Go Live: All 3" will show the
"Start recording or casting?" system dialog three times in a row --
tap "Start now" each time.
