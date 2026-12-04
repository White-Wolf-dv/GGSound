
<h1 align="center">🎧 GGsound</h1>

<div align="center">

![.NET 11](https://img.shields.io/badge/.NET-11.0-512BD4?style=for-the-badge&logo=dotnet&logoColor=white)
![Build](https://img.shields.io/badge/Kotlin-2.5-8027F5?style=for-the-badge)
</br>
![Build](https://img.shields.io/badge/Android-8.0+-27F5D3?style=for-the-badge)
![Platform](https://img.shields.io/badge/Platform-Windows%20x64-0078D6?style=for-the-badge&logo=windows&logoColor=white)
![Audio](https://img.shields.io/badge/Audio-32--bit%20Float%20TCP-10B981?style=for-the-badge)


</div>


**Bit-Perfect Real-Time Audio Streaming Over LAN / Wi-Fi for Windows & Android**

Stream system audio seamlessly between **Windows PCs and Android devices** on the same network with studio-grade **32-bit Float** quality, zero packet loss over **TCP**, a built-in **5-band real-time equalizer**, and a sleek dark UI.

## ✨ Features

### 🖥️ Core & Windows Features

* **🎵 Studio-Grade Lossless Quality (32-bit IEEE Float):** Captures raw system audio directly via `WASAPI Loopback` (no *Stereo Mix* required) at your sound card's native sample rate.

* **🚀 TCP Bit-Perfect Engine (`NoDelay` + 60ms Pre-Buffer):** Guarantees zero dropped or out-of-order packets over both Ethernet and Wi-Fi, preserving full bass depth and crystal-clear highs.

* **🎛️ Real-Time 5-Band Equalizer:** Live adjustable bands (`60Hz`, `230Hz`, `910Hz`, `3.6kHz`, `14kHz` from `-12 dB` to `+12 dB`) with 5 built-in presets (`Flat`, `Bass`, `Vocal`, `Rock`, `Treble`) and a soft limiter (`Tanh`) to prevent clipping.

* **🔄 All-in-One Sender & Receiver:** Run the same lightweight app on all devices and switch between **Sender** and **Receiver** modes with a single click.

* **🔊 Custom Audio Output Selection:** Choose any active playback device (speakers, headphones, Bluetooth audio) on the Windows receiver with automatic sample-rate resampling.

* **🌐 Smart Network Detection:** Receiver binds to `0.0.0.0`, automatically detects your real local IP (filtering out VMware, VirtualBox, WSL, and VPN adapters), and provides a one-click **Copy IP** button.

* **🖥️ Modern Borderless Dark UI & System Tray:** Includes a real-time VU meter, custom multi-resolution icon, and background **Minimize to System Tray** support with quick-action context menu.

### 📱 Android Features (PC ↔ Android)

* **🔀 Full Two-Way Streaming:** Stream audio from **PC → Android** (turn your phone into a wireless speaker/headphone receiver) or **Android → PC** (stream phone audio directly to your computer's speakers).

* **🎙️ Dual Audio Sources on Android Sender:**

  * **Internal Audio (Android 10+):** Capture and stream system/media audio directly from your phone to your PC.

  * **Microphone:** Use your Android phone as a low-latency wireless microphone for your PC (supported on Android 8.0+).

* **⚡ Low-Latency Native Playback:** Uses Android's `AudioTrack` in `LOW_LATENCY` mode with native **32-bit Float** support and the exact same **5-band real-time equalizer** and presets as the Windows app.

* **🔋 Uninterrupted Background Streaming:** Runs inside a persistent Foreground Service with `WakeLock`, low-latency `WifiLock`, and a quick-stop notification so audio never drops when your screen turns off.


<div align="center">
  <img src="https://github.com/White-Wolf-dv/White-Wolf-dv/blob/main/Gif/55.gif" width="500" />
</div>



## 🚀 Quick Start

### Option A: PC → PC or PC → Android

1. **On the Receiver (PC or Android):**

   * Launch **GGsound** and switch to **Receiver** mode.

   * Note or click **Copy IP** to copy the displayed local IP address.

   * *(Windows only)* Select your desired **Audio Output** device (speakers, headphones, etc.).

   * Click **Start Receiving**.

2. **On the Sender (PC):**

   * Launch **GGsound** in **Sender** mode.

   * Enter the Receiver's IP address and make sure the **TCP Port** matches (default: `5005`).

   * Click **Start Sending**.

### Option B: Android → PC

1. **On the Receiver (PC):**

   * Launch **GGsound** in **Receiver** mode, choose your **Audio Output**, and click **Start Receiving**.

2. **On the Sender (Android):**

   * Launch **GGsound** and switch to **Sender** mode.

   * Enter your PC's local IP address and verify the **TCP Port** (`5005`).

   * Choose your **Audio Source**: **Internal Audio** *(Android 10+)* or **Microphone**.

   * Tap **Start Sending** and grant the requested audio/capture permission.

> 💡 **Pro Tip:** For maximum dynamic range and bass when streaming from Windows, set the Windows volume on the **Sender PC to 100%** and control the listening volume from the **Receiver**.

## 🛠️ Build from Source (Windows)

### Prerequisites

* [Windows 10 / 11 (x64)](https://www.microsoft.com/windows)

* [.NET 11 SDK](https://dotnet.microsoft.com/download)

### Run Locally

```
git clone https://github.com/White-Wolf-dv/GGsound.git
cd GGsound
dotnet run

```

### Publish Standalone `.exe` (Single File)

```
dotnet publish -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true

```

The standalone executable will be generated in:

```
bin/Release/net11.0-windows/win-x64/publish/

```

<div align="center">
  <img src="https://github.com/White-Wolf-dv/White-Wolf-dv/blob/main/Gif/56.gif" width="500" />
</div>


## 🧰 Troubleshooting

* **Can't connect to Receiver:** Make sure both devices are on the same local network (LAN / Wi-Fi) and that Windows Firewall allows inbound **TCP** traffic on port `5005` on the Receiver PC:

  ```
  New-NetFirewallRule -DisplayName "GGsound (TCP 5005)" -Direction Inbound -Protocol TCP -LocalPort 5005 -Action Allow
  
  ```

* **Bluetooth Headphones Sound Muffled:** In the Windows Receiver's Audio Output dropdown, make sure you select the **Stereo** profile instead of *Hands-Free AG Audio*.

* **No Audio Captured on Windows Sender:** Ensure audio is playing through the default Windows playback device on the Sender PC.

* **Android Internal Audio Silent in Certain Apps:** Internal audio capture requires **Android 10 (API 29) or higher**. Some DRM-protected apps explicitly block audio playback capture at the OS level.

* **Audio Cuts Out When Android Screen Is Off:** Disable aggressive battery optimization for **GGsound** in your phone's battery settings.

## 🏗️ Tech Stack

* **Windows App:** .NET 11 (WPF), [NAudio](https://github.com/naudio/NAudio) (`WASAPI Loopback`, `WasapiOut`, `WdlResamplingSampleProvider`), Inno Setup (`LZMA2`)

* **Android App:** Kotlin, `AudioTrack` (`PERFORMANCE_MODE_LOW_LATENCY`, 32-bit Float), `AudioRecord` & `AudioPlaybackCapture` (`MediaProjection`), Foreground Service

* **Shared Transport Protocol:** Raw TCP Stream (`NoDelay = true`) with custom 16-byte Little-Endian format header and 5-band RBJ Peaking EQ + `Tanh` soft limiter

## 📄 License

This project is licensed under the **PolyForm Noncommercial License 1.0.0**, with additional attribution requirements.

* Free for personal and non-commercial use.

* Modification and redistribution are permitted for non-commercial purposes.

* Commercial use, sale, or monetization is prohibited without prior written permission from the original author.

* Proper credit to the original author must be preserved in any project using this software or any part of it.

**Original Author:** White-Wolf-dv.

**Original Repository:** \[https://github.com/White-Wolf-dv/GGSound\]

See the [LICENSE](./LICENSE) file for the complete license terms and additional attribution requirements.

© 2026 White-Wolf-dv. All rights reserved.
