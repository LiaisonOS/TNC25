# TNC25

**A software TNC for Android.** TNC25 turns an Android phone into a packet-radio
modem: it runs the proven [Dire Wolf](https://github.com/wb2osz/direwolf) modem
core natively on the phone and serves standard **KISS over TCP** on
`127.0.0.1:8001`, so any KISS-capable app on the same phone can key a radio
through it — no hardware TNC required.

Built for the **DigiRig Lite** (USB audio + CM108 GPIO PTT), and works with any
similar USB audio interface that uses CM108-style HID PTT (e.g. AIOC).

## Features

- AFSK **300** bd (1600/1800 Hz, HF), **1200** bd (1200/2200 Hz, VHF/UHF) and
  **9600** bd G3RUH modems, straight from the Dire Wolf 1.8.1 DSP core.
  1200 bd is validated on the air with a DigiRig Lite; 300 and 9600 pass
  loopback testing but have not been RF-validated yet
- KISS/TCP server on `127.0.0.1:8001` — compatible with
  [Mesh25](https://github.com/LiaisonOS/Mesh25-Android), APRSdroid, Woad and
  anything else that speaks TCP KISS
- USB audio in/out with automatic device selection, RX level meter
- CM108 HID PTT (GPIO3), with USB permission handling
- Foreground service keeps the modem alive while client apps are in front
- Loopback self-test mode when no USB interface is attached

## How it fits together

```
 Mesh25 / APRSdroid / Woad ──TCP KISS :8001──> TNC25 ──USB──> DigiRig Lite ──> radio
```

TNC25 is a standalone app, just like Dire Wolf is a standalone program on
Linux. Client apps talk to it over a local socket only.

## Building

Open the project in Android Studio (AGP 8.7, Gradle 8.9, JDK 17+, NDK
26.1). The native modem (`core/` + `app/src/main/cpp/`) builds automatically
via CMake into `libdwcore.so` (arm64-v8a).

`harness/` contains a desktop TX→RX loopback test of the extracted modem core
(`./build-harness.sh`), useful when touching anything under `core/`.

## Usage

1. Plug the DigiRig Lite into the phone (USB-C OTG), connect it to the radio.
2. Start TNC25, grant microphone and USB permissions, pick the baud rate,
   press **Start**.
3. In your client app, connect to a KISS TNC at `tcp:127.0.0.1:8001`
   (Mesh25 Android lists it as "TNC25 (this phone)").

## Credits & license

The modem DSP under `core/` is unmodified source from
**Dire Wolf 1.8.1** by John Langner, WB2OSZ — all credit for the
modem itself goes to the Dire Wolf project. The Android application,
JNI glue and KISS server are by VA2OPS.

Licensed under the **GNU General Public License v2** (see `LICENSE`),
the same license as Dire Wolf.
