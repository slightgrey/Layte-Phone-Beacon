# Layte Beacon: find the family's phones on home Wi-Fi

Ring a misplaced Android phone from any other phone on the same Wi-Fi network or phone hotspot. No internet, account or server is needed.

Developer: Vincent Layte

- **My Beacon** tab: switch the beacon ON so this phone can be found. It stays on in the background and turns back on after a restart.
- **Find Phones** tab: lists every phone on the Wi-Fi that has its beacon ON. Tap **Ring**. The lost phone plays its alarm sound at full volume (even on silent), vibrates and blinks its flashlight until someone taps **Found it!**, or for 60 seconds.

## Build
Open this folder in Android Studio, or from a terminal run:
```
gradlew assembleRelease        # → app/build/outputs/apk/release/app-release.apk
gradlew testDebugUnitTest      # protocol unit tests
```
(The release build is signed with the debug key so it installs directly; this app is for family sideloading, not the Play Store.)

## Install on each phone
- **USB:** enable Developer options → USB debugging, then `adb install -r app-release.apk`.
- **Without a cable:** copy the APK to the phone (Drive, USB, chat), open it, and allow "Install unknown apps" when asked.

## One-time setup on every phone
1. Open Layte Beacon, set a **name** (e.g. "Mia's phone") and switch the beacon **ON**.
2. Work through the **Setup** card: allow notifications, allow full-screen alerts, set the battery setting to **Don't restrict**.
3. On Samsung, Xiaomi, OPPO, vivo or Huawei phones, also follow the auto-start / background hint shown in the card. Otherwise the phone may stop listening after a while.

## How it works
Plain UDP on port **45454** on the local network:
- The searching phone broadcasts `discover` every 2 s while the Find tab is open.
- Each phone with Beacon ON replies `here` (name, model, battery).
- `ring` / `stop` go directly to that phone, which answers `ack`. The sender retries 3 times.

Phones with Beacon ON never broadcast; they only reply. Any phone running the app on the same Wi-Fi can ring them, so use it on a home network you trust.

## Troubleshooting
- **No phones show up:** both phones must be on the *same* Wi-Fi network (not a guest network). Some routers have "AP isolation" / "client isolation", which blocks phones from talking to each other. Turn it off.
- **Shows up only when the screen is on:** battery restrictions are still active on that phone; see the Setup card.
