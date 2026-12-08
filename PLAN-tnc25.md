# TNC25 — standalone soft TNC for Android (Direwolf core + DigiRig Lite)

Goal: an Android app that IS the TNC, exactly like direwolf on Linux: Direwolf's
modem core + a KISS-over-TCP server on 127.0.0.1:8001 + a small status UI.
Any KISS-capable app connects to it — Mesh25 Android first, but also APRSdroid
and Woad (both already speak TCP KISS), and every future LiaisonOS app.
Phone + DigiRig Lite + any radio with a mic/speaker jack = full packet station.

## Why standalone (decided 2026-12-07)
- **Licence clean**: TNC25 is GPL-2 (direwolf's licence, unchanged).
  Mesh25 stays MIT. They talk over a socket — no linking, nothing relicensed.
- **Mirrors the desktop**: Mesh25 already talks KISS/TCP to direwolf on
  LiaisonOS; the Android side becomes the same picture.
- **Reusable**: one soft TNC serves the whole Android ham ecosystem.
- **Clean ownership**: USB audio device, CM108 PTT, USB permission dialogs,
  foreground service, audio-level UI all live in the TNC app; Mesh25 stays pure.

## Direwolf core facts (evaluated 1.8.1, clone at ~/src/direwolf)
- Plain portable C; the extraction set is mapped by direwolf's own tools:
  - **atest** (RX from WAV, no audio hw) = RX file list: demod.c, demod_afsk.c,
    demod_psk.c, demod_9600.c, dsp.c, hdlc_rec.c, hdlc_rec2.c, multi_modem.c,
    rrbb.c, fcs_calc.c, ax25_pad.c, ax25_pad2.c, fx25_*.c, il2p_*.c, dtime_now.c.
  - **gen_packets** (TX to WAV) adds: hdlc_send.c, gen_tone.c, fx25_send.c,
    il2p_send.c.
- Seams are four functions: `demod_init()` + `demod_process_sample()` (PCM in);
  we implement `dlq_rec_frame()` (frames out), `audio_put()` (TX PCM out),
  `ptt_set()` (keying). Plus `kiss_frame.c` for KISS framing on the socket.
- Free riders: 300 / 1200 / 9600 bps modems, FX.25 + IL2P FEC.
- Left behind: config.c, server.c/kissnet.c (we do our own small socket
  server), digipeater, APRS decode, GPS, CLI — everything else.

## App shape
- **Kotlin + Compose + NDK** (recommended): tiny APK, no Qt runtime; same
  toolchain as Mesh25Remote, built/signed in Android Studio with
  liaisonos-release.jks. (Qt fallback possible but brings ~40 MB for a meter
  and a log view.)
- Package `os.liaison.tnc25`. Repo later: LiaisonOS/TNC25, public,
  GPL-2, direwolf files pristine in `core/` pinned at 1.8.1.
- `core/` — the ~25 direwolf files, unmodified.
- `core/dw_shim.c` — our seam implementations + minimal `struct audio_s`
  setup (48 kHz mono, modem speed), JNI entry points.
- Kotlin pieces:
  - `TncService` — foreground service (type connectedDevice), owns everything.
  - `KissServer` — TCP listener on 127.0.0.1:8001 (config'able), KISS frames
    in/out, multiple clients OK.
  - `UsbAudio` — USB audio class in/out, 48 kHz int16 (AudioRecord/AudioTrack
    with the USB device routed; AAudio if routing misbehaves).
  - `Cm108Ptt` — USB Host API, claim HID interface, GPIO output report
    (DigiRig Lite / AIOC style), with a GPIO-pin setting.
  - UI: RX audio level meter (the direwolf `alevel`), last-decodes log, PTT
    indicator, modem speed 300/1200/9600, port, start/stop.

## Mesh25 side (tiny, separate task in Mesh25-Android)
- New TNC type "TCP KISS (localhost)" — host/port, default 127.0.0.1:8001.
  Engine already speaks KISS; this is a socket client next to Bluetooth/USB.

## Phases
1. **Desktop harness proof** — ✅ DONE 2026-12-07: core/ (58 files incl.
   LICENSE-direwolf) + harness/ (dw_shim.c, harness.c, build-harness.sh);
   TX→RX loopback PASS 20/20 frames at 300, 1200 and 9600 baud. Extra seams
   found beyond the four planned: `get_input()` stub (TXINH) and
   `-DMAJOR_VERSION/-DMINOR_VERSION` defines; `chan_medium[]` is top-level
   in audio_s, not per-achan. SANITY_NONE used (Mesh25 payloads aren't APRS).
2. **Skeleton app** — ✅ DONE 2026-12-08: built in Studio, ran on phone,
   loopback PASS 20/20 at 300, 1200 AND 9600 baud on device. full Gradle project at repo root (AGP 8.7.3 / Kotlin
   2.0.21 / compileSdk 35 / minSdk 26, same pins as Mesh25Remote), NDK CMake
   builds core/ + dw_jni.c into libdwcore.so (arm64, verified file-by-file
   with NDK clang), DwCore.kt (single-thread dispatcher), TncService
   skeleton (connectedDevice FGS), Compose UI with 300/1200/9600 selector +
   loopback runner + decode log. Android twist: bionic has strlcpy/strlcat,
   so -DHAVE_STRLCPY/-DHAVE_STRLCAT and no compat files.
3. **KISS server + first client** — ✅ DONE 2026-12-08: tested on phone,
   Mesh25 connects via "TNC25 (this phone)", beacons show as TX/RX
   pairs in the TNC log and echo back to Mesh25. Two field fixes:
   FGS type specialUse (connectedDevice is refused without a device
   permission — Mesh25Remote pattern) and nativeFrameDesc must sanitize
   to ASCII (NewStringUTF ABORTS on binary Mesh25 payloads). TNC25: Kiss.kt (framing), KissServer.kt
   (127.0.0.1:8001, multi-client), Tnc.kt (modem pump, loopback audio,
   self-test), service wired, new control-panel UI; JNI grew
   nativeTxFrame / nativePollDecodedRaw / nativeFrameDesc (raw AX.25
   both ways). Mesh25: KissTnc gained a third transport "tcp:host:port"
   (QTcpSocket, auto-retry like Bluetooth) and scan() always lists
   "TNC25 (this phone)" → tcp:127.0.0.1:8001. Radio test over a
   cable/bench comes with phase 4 audio.
4. **DigiRig Lite bench** — ✅ DONE 2026-12-08: WORKING on air, same day.
   UsbAudioIo (48 kHz, UNPROCESSED w/ VOICE_RECOGNITION fallback) +
   Cm108Ptt (HID SET_REPORT {0,iodata,iomask,0}, GPIO3) + RX level meter.
   Field lessons: RECORD_AUDIO runtime permission is required for USB
   line-in; audio init must never crash the service (falls back to
   loopback); USB permission via mutable PendingIntent broadcast.
5. **Release**: repo public (GPL-2 statement), signed APK to
   releases.liaisonos.com/APK/TNC25.apk, Downloads page entry.

## v1 scope / limits
- 1200 AFSK validated first; 300/9600 selectable, bench-validated after.
- Half duplex, 48 kHz fixed, USB audio only (no acoustic coupling via phone
  mic/speaker in v1).
- Direwolf files stay pristine — all glue in dw_shim.c, upstream updates easy.

## Later
- RX-only monitor mode (no PTT; any audio input).
- Multi-speed simultaneous RX (direwolf multi_modem can).
- IL2P / FX.25 toggle once both ends speak it.
- Bluetooth audio radios? Phone-internal AGWPE port? Only if asked for.
