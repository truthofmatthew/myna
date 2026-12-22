# Phase 0 spikes

Test phone: Galaxy S24 FE (SM-S721B, Exynos 2400e), Android 17 (API 37), One UI 9.0. Mac: macOS 27.0, Xcode 27.1.

## Camera and mic stream: works

`scrcpy 5.0.1 --video-source=camera --camera-id=1 --camera-size=1280x720 --camera-fps=30 --audio-source=mic` over USB recorded 310 frames in about 10.4 s (30 fps), H.264 720p plus Opus 48 kHz.

- Cameras: 0 back 4080x3060, 1 front 3648x2736, 2 back 4000x3000, 3 front 3280x2268. All at 15/20/24/30 fps.
- Hardware encoders: `c2.exynos.h264.encoder` and `c2.exynos.hevc.encoder`. Opus and AAC are software only.
- Not measured yet: latency from camera to screen. That needs someone watching a clock on both screens.

## SMS and RCS: plan changes

- The default SMS app is **Samsung Messages** (`com.samsung.android.messaging`), not Google Messages, and the dialer is Samsung's.
- Recent incoming messages are in the SMS provider (`content://sms`), with dates matching their notifications. So for this phone the SMS provider covers incoming texts and the notification listener is a backup, not the main path.
- Not tested yet: replying from a live Samsung Messages notification. There was no unread message notification to inspect.

## Bluetooth hands-free calling: call control works, audio is not supported

- The macOS 27 SDK still ships `IOBluetoothHandsFreeDevice`, and none of it is marked deprecated.
- `spikes/hfp` is the test tool. A bare binary is killed by macOS privacy checks, which look at the launching process, so it runs as a small `.app` with `NSBluetoothAlwaysUsageDescription`, started with `open`. stdout must be line-buffered or the log stays empty until exit.
- **Connects:** the service-level connection comes up in about 2 s. The phone reports service, signal, battery and call setup, and offers SMS notifications over Bluetooth (`+CNMI`).
- **Status works:** calls dialed on the phone show up on the Mac as `callSetup=2` (dialing), 3 (ringing), `callActive=1` (connected), then 0.
- **Dialing and hanging up work:** `dialNumber("162")` placed the call (17:16:47); it connected at 17:16:51, and `endCall` hung it up at 17:17:13.
- **Audio fails:** the phone tries Bluetooth audio to the Mac, then falls back to the earpiece within 0.6 s. Asking for it with `transferAudioToComputer` returned `kIOReturnUnsupported` (0xE00002C7) for the audio link, and no Bluetooth audio device appeared in macOS. macOS 27 doesn't let a third-party app carry call audio as a hands-free device.
- **Decision:** calls are control-only. The Mac shows the caller and can dial, answer, reject and hang up; the conversation happens on the phone (or on earbuds connected to the phone). Android can't relay cellular call audio over Wi-Fi either, so there's no other route.

## Camera and mic in Meet: Chrome extension instead of a camera extension

- A system camera extension needs a paid Apple Developer team, and the older camera plug-ins stopped loading in macOS 14. Without a paid account, Myna uses a Chrome extension for Meet instead.
- `chrome/` is that extension. On meet.google.com it adds "Myna Camera (phone)" and "Myna Mic (phone)" to the device list, and serves them from the phone stream:
  - video: H.264 decoded with WebCodecs `VideoDecoder`;
  - audio: raw 48 kHz stereo PCM;
  - both written into `MediaStreamTrackGenerator` tracks.
- `spikes/meet-bridge/bridge.mjs` stands in for the Android app: it starts scrcpy's phone-side server over adb and passes the camera and mic to `http://127.0.0.1:8737/av`.
- scrcpy 5 stream format: a 4-byte codec id, then 12-byte headers. A header with the top bit set is a session packet (flags, width, height) with no payload. Media packets have bit 62 = config and bit 61 = key frame, and pts in the low 61 bits.
- **Test page works** (`http://127.0.0.1:8737/`, Chrome 152): `avc1.640020` 1280x720 at about 30 fps, decoded frames equal received packets, and the mic level moves.
- Not tested yet: Meet itself, including Chrome's local network prompt when meet.google.com fetches from 127.0.0.1.

### Meet test results

- **Meet in Edge works** once meet.google.com is allowed **Local network access** (`edge://settings/content/siteDetails?site=https%3A%2F%2Fmeet.google.com`). Without it, Chromium blocks the page's request to `127.0.0.1` ("Permission was denied for this request to access the `loopback` address space"). Meet's own service worker also handles these requests. The real extension should fetch from its own extension context (host permission for the bridge) instead of from the page.
- **Devices:** the extension lists Myna Front Camera (default, listed first), Myna Back Camera and Myna Mic. Video and mic are separate streams (`/video?camera=front|back`, `/audio`), so switching cameras keeps the mic running. Stopping the last track for a camera closes its phone stream and frees the camera.
- **Rotation:** front camera sensor 270°, back 90°. For landscape with the top on the right, both need a 180° turn (`capture_orientation=180`, the bridge default, `MYNA_ORIENTATION` overrides it). The Android app should follow the phone's rotation instead.
- **Wireless:** confirmed in Meet with the cable unplugged. Works with adb over Wi-Fi: `adb tcpip 5555` while on USB, then `adb connect <phone-ip>:5555`, approve the prompt on the phone, and start the bridge with `ANDROID_SERIAL=<phone-ip>:5555`. In 5 s it moved 576 KB of video and 411 KB of mic audio in 3 s (raw stereo PCM is about 190 KB/s). Lasts until the phone restarts. Raw PCM should become Opus once the Android app replaces this stand-in.
- USB approval got stuck on "unauthorized" for a while after `adb tcpip`; it cleared after a replug and Allow.

## Phase 1 result (November 6, 2026)

The Myna Android app and Mac app replace scrcpy and the Node bridge. Paired by QR, connected over Wi-Fi with protocol v1, and **Meet in Edge shows the phone's camera and mic**.

Bugs found on the way:
- The phone's Wi-Fi was off, so connections went out over mobile data. The app now binds its socket to the Wi-Fi network and says "Turn on Wi-Fi" when there's none.
- The Mac app freed new connections before the handshake (nothing retained the `PhoneLink`), so the phone hung on "Connecting".
- Network.framework connections don't show in `lsof`; check from the phone's side or pull a stream from 127.0.0.1:8737 instead.

## Camera polish (November 6, 2026)

Confirmed in Meet (Edge) with meet.google.com's Local network access set back to Ask: the extension's relay frame fetches the streams with its own host permission, so Meet needs no site setting. Mic is Opus at 32 kbit/s (about 3 KB/s on the wire, against about 95 KB/s of raw PCM before).

## Phase 2: texts (November 6, 2026)

Confirmed: the Mac's Messages window shows the phone's conversations (newest 2000 of 40,715 texts) with contact names. Sending texts from the Mac works too. Not yet confirmed by hand: replying from a notification.

## SMS role batches (November 6, 2026)

Apply on Phone worked: Myna took the SMS role and applied the batch. But Samsung Messages did **not** ask for the role back when opened, so Myna stayed the SMS app (and got incoming texts) until it was given back with `adb shell cmd role add-role-holder android.app.role.SMS com.samsung.android.messaging`. The phone now opens Default apps after a batch, and Myna's main screen shows a give-back button while it holds the role.

## Call audio on the Mac: second try (November 6, 2026)

Retried with `IOBluetoothHandsFreeDevice.connectSCO()` (not just `transferAudioToComputer`) during an active call to 162: refused again with `kIOReturnUnsupported` (0xE00002C7). No Bluetooth audio device appears on the Mac, and the phone falls back to its earpiece 0.6 s after trying the Mac. Settled: macOS 27 doesn't carry call audio for third-party apps. Calls stay control-only; when the Mac answers or dials, the phone switches to its loudspeaker (menu toggle "Speakerphone for Calls from Mac").

Calling from the Messages window works (confirmed by hand).

## Speakerphone for calls from the Mac (November 6, 2026)

`AudioManager.setCommunicationDevice` and `setSpeakerphoneOn` during a cell call were ignored on Android 17: Telecom kept the earpiece. Only a service in the call may change a cell call's route. This phone has no CALL_COMPANION role, but a non-UI `InCallService` is bound for apps holding `MANAGE_ONGOING_CALLS` (the permission watch apps get). Granting it with `adb shell appops set com.truthofmatthew.myna MANAGE_ONGOING_CALLS allow` works: Telecom bound Myna's `InCall` service during a test call. Myna now uses `setAudioRoute(ROUTE_SPEAKER)` from that service, and a call placed from the Mac goes to speaker (confirmed by hand).

## Bluetooth link (December 17, 2026)

BLE L2CAP channel from the phone to the Mac, Bluetooth first and Wi-Fi as the fallback (docs/PROTOCOL.md, "Bluetooth"). Tested with the S24 FE and a MacBook Air, both release builds:

- **Bluetooth only** (phone Wi-Fi off): connects in about 3 s and shows "Connected to … over Bluetooth". The mic streams over it.
- **Bug found and fixed:** the Mac read the channel once per "bytes available" event, so the phone's side filled up ("Socket congestion" in its Bluetooth log) and nothing after the hello arrived. The Mac now drains the stream each time, and schedules it in the common run loop modes so an open menu doesn't stall it.
- **Wi-Fi fallback:** with Myna's Bluetooth permission taken away, it connects over Wi-Fi.
- **Camera:** on Bluetooth with Wi-Fi available, asking for video moves the phone to Wi-Fi (10.9 MB in 25 s), and the browser's stream carries on across the switch. With Wi-Fi off it tries Wi-Fi once, then streams over Bluetooth at about 190 kbit/s (choppy), without looping.
- **Throughput:** about 30 KB/s from phone to Mac. A full load of 40,708 texts (10.2 MB of JSON) takes about 4.5 minutes; it happens once, since the Mac keeps the texts in an encrypted database (from 0.3.7). Reconnects only fetch what changed.
- **Compressed texts:** messages over 1 KiB now go as raw DEFLATE (frame type 4) once the Mac says it reads them. The same full load is 1.84 MB instead of 10.2 MB and takes about 65 s over Bluetooth instead of 4.5 minutes.

## Call audio on the Mac: third try, through adb's shell user (December 17, 2026)

Apps can't touch cell call audio, but adb's shell user holds `CALL_AUDIO_INTERCEPTION`, `CAPTURE_AUDIO_OUTPUT`, `MODIFY_AUDIO_ROUTING` and `MODIFY_PHONE_STATE`. Android 13's `AudioManager.getCallDownlinkExtractionAudioRecord` and `getCallUplinkInjectionAudioTrack` need the first. `spikes/call-audio/Probe.java` runs as the shell user with `app_process` (like scrcpy's server) and tries them.

- `isPstnCallAudioInterceptable()` is **true** on the S24 FE.
- **Downlink works:** during a call to 162 placed from the Mac, the extraction record read the far side at speech level (RMS about 2,500, peaks up to 22,797) for the 5 s the announcement played, then -3 (`ERROR_INVALID_OPERATION`) once the call ended.
- Not tested yet: uplink injection, which needs a person on the other end to say they hear it.
- Built into Myna as `CallAudioHelper` (phone, shell user) and `CallAudio` (Mac), with **Set Up Call Audio…** in the menu running adb. The menu flow is tested: it starts the helper, the phone reports it ready, and the menu shows **Call Audio on Mac**.
- **First live call:** the Mac's engine failed with -10875 (voice processing couldn't initialize the output) because the mixer and output nodes didn't exist yet; a second call worked. Myna now creates them before turning voice processing on. On the working call to 162 the far side played on the Mac's speakers and the phone's injection track took 87,996 samples (about 5.5 s) of the Mac's mic. Not confirmed yet: that a person on the other end hears it.
- **Calls with a person:** µ-law (16 KB/s each way) was too much for Bluetooth: the far side reached the Mac about 13 s late by the end of a call (still hearing the ringback after the answer), and the helper dropped 40% of the Mac's mic until it paced its writes. The Mac's 7-channel voice-processing input also downmixed to silence until Myna took the first channel. Call audio is now Opus at 16 kbit/s (40 bytes per 20 ms, tested both ways between the Mac's AVAudioConverter and the phone's MediaCodec on a 440 Hz tone; the phone's decoder puts out 48 kHz, brought down to 16), with at most 200 ms queued at each step.
