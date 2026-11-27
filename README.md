<div align="center">

# 🎧 GGsound

**Bit-Perfect Real-Time Audio Streaming Over LAN / Wi-Fi for Windows**

Stream your PC's system audio to another computer on the same network with studio-grade **32-bit Float** quality, zero packet loss over **TCP**, a built-in **5-band real-time equalizer**, and a sleek dark UI.

![.NET 11](https://img.shields.io/badge/.NET-11.0-512BD4?style=for-the-badge&logo=dotnet&logoColor=white)
![Platform](https://img.shields.io/badge/Platform-Windows%20x64-0078D6?style=for-the-badge&logo=windows&logoColor=white)
![Audio](https://img.shields.io/badge/Audio-32--bit%20Float%20TCP-10B981?style=for-the-badge)
![License](https://img.shields.io/badge/License-MIT-3B82F6?style=for-the-badge)

</div>

---

## ✨ Features

- **🎵 Studio-Grade Lossless Quality (32-bit IEEE Float):** Captures raw system audio directly via `WASAPI Loopback` (no *Stereo Mix* required) at your sound card's native sample rate.
- **🚀 TCP Bit-Perfect Engine (`NoDelay` + 60ms Pre-Buffer):** Guarantees zero dropped or out-of-order packets over both Ethernet and Wi-Fi, preserving full bass depth and crystal-clear highs.
- **🎛️ Real-Time 5-Band Equalizer:** Live adjustable bands (`60Hz`, `230Hz`, `910Hz`, `3.6kHz`, `14kHz` from `-12 dB` to `+12 dB`) with 5 built-in presets (`Flat`, `Bass`, `Vocal`, `Rock`, `Treble`) and a soft limiter (`Tanh`) to prevent clipping.
- **🔄 All-in-One Sender & Receiver:** Run the same lightweight app on both PCs and switch between **Sender** and **Receiver** modes with a single click.
- **🔊 Custom Audio Output Selection:** Choose any active playback device (speakers, headphones, Bluetooth audio) on the receiver with automatic sample-rate resampling.
- **🌐 Smart Network Detection:** Receiver binds to `0.0.0.0`, automatically detects your real local IP (filtering out VMware, VirtualBox, WSL, and VPN adapters), and provides a one-click **Copy IP** button.
- **🖥️ Modern Borderless Dark UI & System Tray:** Includes a real-time VU meter, custom multi-resolution icon, and background **Minimize to System Tray** support with quick-action context menu.

<br>
<div align="center">
  <img src="https://github.com/White-Wolf-dv/White-Wolf-dv/blob/main/Gif/55.gif"  width="550" />
</div>

## 🚀 Quick Start

### 1. Receiver PC (Plays the Audio)
1. Launch **GGsound** and switch to **Receiver** mode.
2. Note or click **Copy IP** to copy the displayed local IP address.
3. Select your desired **Audio Output** device (speakers, headphones, etc.).
4. Click **Start Receiving**.

### 2. Sender PC (Streams the Audio)
1. Launch **GGsound** in **Sender** mode.
2. Enter the Receiver's IP address and make sure the **TCP Port** matches (default: `5005`).
3. Click **Start Sending**.

> 💡 **Pro Tip:** For maximum dynamic range and bass, set the Windows volume on the **Sender PC to 100%** and control the listening volume from the **Receiver PC**.

---

<br>
<div align="center">
  <img src="https://github.com/White-Wolf-dv/White-Wolf-dv/blob/main/Gif/56.gif" width="550" />
</div>

## 🛠️ Build from Source

### Prerequisites
- [Windows 10 / 11 (x64)](https://www.microsoft.com/windows)
- [.NET 11 SDK](https://dotnet.microsoft.com/download)

### Run Locally
```bash
git clone https://github.com/White-Wolf-dv/GGsound.git
cd GGsound
dotnet run
```

### Publish Standalone `.exe` (Single File)
```bash
dotnet publish -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true
```
The standalone executable will be generated in:
```text
bin/Release/net11.0-windows/win-x64/publish/
```

---

## 📦 Creating the Windows Installer

GGsound includes an **Inno Setup** script (`.iss`) that packages the app, creates desktop/startup shortcuts, and automatically configures the Windows Firewall rule for TCP port `5005` (with clean removal on uninstall).

1. Run the `dotnet publish` command above.
2. Open the `.iss` script in [Inno Setup](https://jrsoftware.org/isinfo.php).
3. Press `Ctrl + F9` to compile the installer into the `InstallerOutput/` directory.

---

## 🧰 Troubleshooting

- **Can't connect to Receiver:** Make sure both PCs are on the same local network (LAN / Wi-Fi) and that Windows Firewall allows inbound **TCP** traffic on port `5005` on the Receiver PC:
  ```powershell
  New-NetFirewallRule -DisplayName "GGsound (TCP 5005)" -Direction Inbound -Protocol TCP -LocalPort 5005 -Action Allow
  ```
- **Bluetooth Headphones Sound Muffled:** In the Receiver's Audio Output dropdown, make sure you select the **Stereo** profile instead of *Hands-Free AG Audio*.
- **No Audio Captured on Sender:** Ensure audio is playing through the default Windows playback device on the Sender PC.

---

## 🏗️ Tech Stack

- **Framework:** .NET 11 (WPF)
- **Audio Engine:** [NAudio](https://github.com/naudio/NAudio) (`WASAPI Loopback`, `WasapiOut`, `WdlResamplingSampleProvider`)
- **Transport:** Raw TCP Stream (`NoDelay = true`) with custom 16-byte format header
- **Installer:** Inno Setup (`LZMA2`)

---

## 📄 License

This project is licensed under the **PolyForm Noncommercial License 1.0.0**, with additional attribution requirements.

- Free for personal and non-commercial use.
- Modification and redistribution are permitted for non-commercial purposes.
- Commercial use, sale, or monetization is prohibited without prior written permission from the original author.
- Proper credit to the original author must be preserved in any project using this software or any part of it.

**Original Author:** White-Wolf-dv.

**Original Repository:** [https://github.com/White-Wolf-dv/GGSound]

See the [LICENSE](./LICENSE) file for the complete license terms and additional attribution requirements.

© 2026 White-Wolf-dv. All rights reserved.
