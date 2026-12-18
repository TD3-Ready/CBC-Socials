# CBC Kiosk (Fire TV app)

A no-UI kiosk for the hallway TVs at Cinema Baptist Church.

- Opens by itself when the TV turns on (boot, or waking from standby).
- **Every day, outside the service window:** the directions screen (signage) for 25 s, then each announcement for 6.5 s, on a loop.
- **Sundays 10:00–11:15:** the live service from `http://192.168.8.164:8090/cbc.ts`, played with libVLC (the VLC engine, built into the app). ProPresenter's lower thirds are already in that feed. Signage stays on screen until video actually arrives, and the app reconnects by itself if the stream drops.
- All timings, the schedule and the stream address come from the admin page (`kiosk-server`), so changing them needs no reinstall.

## Remote shortcuts (for staff)

| Press | Does |
| --- | --- |
| **Back 5 times quickly** | Leave the kiosk for 15 minutes to use the TV normally. Opening *CBC Kiosk* from the apps row comes back sooner. |
| **Menu** (☰) | Show or hide a status box: TV name, server, last sync, what it's showing. |

## Getting the APK

Every push builds it on GitHub: **Actions → TV kiosk → latest run → Artifacts → cbc-kiosk-apk**.

To build yourself: install Android Studio (or the SDK) and run `./gradlew assembleRelease`; the file is at `app/build/outputs/apk/release/app-release.apk`.

## One-time TV setup (each TV, ~2 minutes)

1. Connect the TV to the **CBC IPTV** Wi-Fi, so it can reach the stream at 192.168.8.164.
2. Turn on developer mode: **Settings → My Fire TV → About**, select the TV name 7 times. Then **Settings → My Fire TV → Developer options**: turn on **ADB debugging** and **Apps from unknown sources**. (Menu names differ slightly between Fire OS versions.)
3. Write down the TV's IP: **Settings → My Fire TV → About → Network**.
4. Optional but recommended: in the TV's picture/power settings, turn off any **auto power off** or **sleep timer**, and set the power-on screen to **Home**.

## Install on all TVs at once

On a laptop on the same network, with [Android platform-tools](https://developer.android.com/tools/releases/platform-tools) (`adb`) installed:

```sh
cd tv-app/scripts
cp tvs.example.txt tvs.txt          # then edit: one "IP  Name" per line
KIOSK_SERVER_URL=https://cbc-kiosk.fly.dev KIOSK_KEY=<the key from fly secrets> \
  ./provision.sh ~/Downloads/app-release.apk
```

Windows (PowerShell):

```powershell
$env:KIOSK_SERVER_URL="https://cbc-kiosk.fly.dev"; $env:KIOSK_KEY="<key>"
.\provision.ps1 -Apk $HOME\Downloads\app-release.apk
```

The first time, each TV shows **"Allow USB debugging?"**. Pick **Always allow from this computer**, then run the script again for any TV that failed. Updating the app later is the same command with the new APK.

The script installs the app, lets it bring itself to the front when the TV wakes, names the TV, points it at the server, and starts it. The TVs then appear on the admin page's **TVs** tab, where you can rename them or mark one **Signage only** so it never switches to the service.

## How "launch when the TV turns on" works

Fire TV doesn't let a third-party app replace the home screen, so the app does it in three ways:
1. On boot, it starts itself.
2. A small background service listens for the screen turning on (waking from standby) and brings the kiosk to the front.
3. Every 15 s, if the kiosk isn't in front (and no one paused it), the service brings it back.

Background launches need the permission `provision.sh` grants (`appops set … SYSTEM_ALERT_WINDOW allow`). That's why we sideload over ADB instead of using the Appstore for these TVs.

## Safety and undoing it

This is a normal app install. It doesn't root the TV, flash firmware, replace the Fire TV home screen or touch system files. Fire TV's own menus, updates and factory reset all keep working.

- **Crash safety valve:** if the app crashes 3 times within 10 minutes, it stops pulling itself to the front, so a bad build can't trap a TV in a loop. Installing a new version or re-running `provision.sh` re-arms it.
- **Turn the kiosk off on one TV, keeping the app:**
  `adb -s <ip>:5555 shell am broadcast -a org.cinemabaptist.kiosk.CONFIGURE -n org.cinemabaptist.kiosk/.ConfigReceiver --ez enforce false`
- **Remove it completely:** `adb -s <ip>:5555 uninstall org.cinemabaptist.kiosk`, or on the TV press Back 5 times, then **Settings → Applications → Manage Installed Applications → CBC Kiosk → Uninstall**.
- **Roll-out tip:** install on one TV first and run it through a Sunday before doing the rest.
