# DVR Share

Android app (package `com.mintess.dvr`) for a car head unit. It finds the dashcam/360 DVR clips on the
external micro SD card and serves them over HTTP, so your phone can browse, play and download them in
any browser. Nothing needs to be installed on the phone.

## How it works

1. Connect the head unit and the phone to the same network. Easiest options:
   - turn on the **phone hotspot** and join it from the head unit Wi-Fi settings, or
   - join the **head unit hotspot** from the phone, or
   - USB tethering.
2. Open **DVR Share** on the head unit and press **Start sharing**.
3. Scan the QR code with the phone (it logs in automatically), or open the shown address,
   e.g. `http://192.168.43.1:8080`, and type the 6-digit PIN.

Web UI: thumbnails grouped by day, search, folder filter, in-browser playback (seeking works),
single download with resume, and multi-select **Download ZIP**.

App: Material 3 dark UI (portrait and landscape), QR code, PIN, connected-device counter,
foreground service so sharing keeps running in the background, optional auto-start when the app opens
or the car boots, custom folder list and port.

Security: the PIN is on by default (random, 6 digits, 5 wrong tries lock that IP for a minute).
Do not disable it on public Wi-Fi: anyone on the network could otherwise see your recordings.

## Build the APK on GitHub

1. Create a new GitHub repository and upload everything from this folder
   (keep the `.github/workflows/build.yml` path).
2. Open the **Actions** tab. The *Build APK* workflow runs on every push
   (or press *Run workflow*).
3. When it finishes, download the **DVR-Share-apk** artifact. It contains `app-release.apk`
   (R8-minified, resource-shrunk, signed with the debug key so it installs directly).

No Gradle wrapper is needed; the workflow installs Gradle 8.9 itself.

## Notes

- `targetSdk` is 28 on purpose, so classic file access to the SD card works on all head units.
- If the SD card is not found automatically, use **Folders** in the app and enter the path
  (for example `/storage/XXXX-XXXX/DVR`).
- Files modified in the last minute are marked **REC** in the web UI (probably still being recorded).
