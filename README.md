# Layte Beacon: Android app to find and ring your family's phones

An **Android app** that rings a misplaced phone from any other phone on the same Wi-Fi network or phone hotspot. No internet, account or server is needed.

**Platforms:** Android 8.0 or newer, plus a Windows desktop app · **Built with:** Kotlin, Jetpack Compose and Compose Multiplatform · **Download:** [latest APK](https://github.com/slightgrey/Layte-Phone-Beacon/releases/latest)

Built by **Vincent Layte** ([GitHub](https://github.com/slightgrey/) · [Website](https://vincelayte.me/) · [Blog](https://blog.vincelayte.me/)). My children put their phones down anywhere and then can't find them, so with one tap any phone in the house can make a lost phone ring loudly, even when it's on silent.

<p align="center">
  <img src="screenshots/my-beacon.png" width="19%" alt="My Beacon tab: beacon switch and phone name">
  <img src="screenshots/find-phones.png" width="19%" alt="Find Phones tab: list of phones with Ring buttons">
  <img src="screenshots/ringing.png" width="19%" alt="Ringing screen: Here I am! with a Found it button">
  <img src="screenshots/battery-alert.png" width="19%" alt="Low battery alert: Mia's phone is at 10%, please charge it">
  <img src="screenshots/about.png" width="19%" alt="About tab with credits">
</p>

## Features
- **My Beacon** tab: switch the beacon ON so this phone can be found. It stays on in the background and turns back on after a restart.
- **Find Phones** tab: lists every phone on the Wi-Fi or hotspot that has its beacon ON. Tap **Ring**. The lost phone plays its alarm sound at full volume (even on silent), vibrates, blinks its flashlight and shows a full-screen **Found it!** button. It rings until someone taps that button or **Stop**, or for 60 seconds.
- **Live status:** each phone shows its battery level and **⚡ Connected to charger** when plugged in. When a ringing phone is stopped (on the phone, by its timeout, or from another device), the **Stop** button everywhere switches back to **Ring** within a few seconds.
- **Offline alerts:** the desktop app notices when a phone drops off the network for 2 minutes (left home, Wi-Fi off, switched off, app stopped) and notifies you, then again when it's back. Phones show a quiet "Not on Wi-Fi" notification while they can't be found.
- **Works while asleep:** phones are found and rung even with the screen off and the phone locked.
- **Low battery alert:** when a phone with Beacon ON drops to its alert level and isn't charging, every other phone with Beacon ON shows *"Mia's phone is at 10%. Please charge Mia's phone."* Each phone can switch this on or off and choose the level (5%, 10%, 15%, 20% or 25%; 10% by default). It's sent once, and again only after the phone has been charged.
- **Wi-Fi or hotspot:** works on home Wi-Fi (including mesh systems in access-point mode) or when one phone hosts a hotspot for the others.
- **Built-in updates** (from v1.5): the phone and desktop apps check this repo's releases and update with one tap. The download is checked against GitHub's SHA-256, and Android only accepts updates signed with the same key. You can switch the automatic check off.
- No accounts, no tracking. Phones only talk to each other on your own network; the internet is used only to check for updates.

## Desktop app (Windows)
Layte Beacon also runs on a Windows PC, so you can keep an eye on the family's phones from your desk:
- A live list of every phone with Beacon ON: name, model, battery level, and which network it's on. **Ring** and **Stop** buttons work just like the phone app.
- **Low-battery alerts** from phones pop up as Windows notifications.
- It searches **every network the PC is on at once**, e.g. Ethernet to the main router *and* Wi-Fi to a mesh/second router, skipping virtual adapters (Hyper-V, VPNs). You can pick one network instead.
- Lives in the **system tray** (closing the window keeps it listening) and can **start with Windows**.
- Phones (v1.4+) list the PC as "💻 Computer" and don't offer to ring it.

Install `LayteBeacon-<version>.msi` from the [latest release](https://github.com/slightgrey/Layte-Phone-Beacon/releases/latest). It installs for your user only, no admin needed. On first start, if the app shows **"Phones can't reach this PC yet"**, click **Allow in firewall**: this adds a Windows Firewall rule for UDP port 45454 on Private networks only (one admin prompt). Make sure your home network is set to **Private** in Windows.

## Build
Open this folder in Android Studio, or from a terminal run:
```
gradlew :app:assembleRelease     # Android → app/build/outputs/apk/release/app-release.apk
gradlew :desktop:run             # run the desktop app
gradlew :desktop:packageMsi      # Windows installer → desktop/build/compose/binaries/main/msi/
gradlew :shared:test             # protocol and network unit tests
```
Official releases are signed with a private release key that is not in this repo. Without that key, `assembleRelease` signs with your local debug key, which works fine for your own phones. To use your own key, point the build at a properties file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) with `-PlayteBeaconSigning=path` or the `LAYTE_BEACON_SIGNING` environment variable.

## Install on each phone
- **USB:** enable Developer options → USB debugging, then `adb install -r app-release.apk`.
- **Without a cable:** copy the APK to the phone (Drive, USB, chat), open it, and allow "Install unknown apps" when asked.

## One-time setup on every phone
1. Open Layte Beacon, set a **name** (e.g. "Mia's phone") and switch the beacon **ON**.
2. Work through the **Setup** card: allow notifications, allow full-screen alerts, set the battery setting to **Don't restrict**.
3. On Samsung, Xiaomi, OPPO, vivo or Huawei phones, also follow the auto-start / background hint shown in the card. Otherwise the phone may stop listening after a while.

## Project layout
- `app/`: Android app
- `desktop/`: Windows desktop app (Compose Multiplatform)
- `shared/`: wire protocol, search and responder, used by both

## How it works
Plain UDP on port **45454** on the local network:
- The searching phone sends `discover` every 2 s while the Find tab is open. It sends it as a broadcast, and also directly to every address on the local network (/24 = 254 addresses), because sleeping phones often filter broadcasts but still receive packets addressed to them.
- Each phone with Beacon ON replies `here` (name, model, battery).
- `ring` / `stop` go directly to that phone, which answers `ack`. The sender retries 3 times.
- `battery` is sent by a phone that reaches its alert level to every beacon it finds, using the same ack/retry.

Phones with Beacon ON never broadcast; they only reply. Any phone running the app on the same Wi-Fi can ring them, so use it on a home network you trust.

## Troubleshooting
- **No phones show up:** both phones must be on the *same* network (not a guest network). A second router or mesh system (e.g. TP-Link Deco) in **router mode** creates a separate network, so set it to **access-point mode**. Some routers have "AP isolation" / "client isolation", which blocks phones from talking to each other. Turn it off.
- **Shows up only when the screen is on:** battery restrictions are still active on that phone; see the Setup card.

## License
MIT, see [LICENSE](LICENSE).
