p pi# Artifi Android companion

This native companion provides the features a browser PWA cannot: a floating A overlay and a user-started microphone foreground service that continues while the activity is not visible. Once enabled, it posts a resume notification after reboot; Android requires a user tap before microphone listening can restart.

## Build

Open `android-native/` in Android Studio with JDK 17 and Android SDK Platform 35 installed, then build the `app` debug variant. This workspace has no Android SDK or Gradle installation, so an APK has not been built or device-tested here.

## First run

1. Start the existing Artifi Python server on the same Android device at `http://127.0.0.1:8080`.
2. Install and open the Android app.
3. Grant microphone and notification permission.
4. Tap **Start background voice** and grant **Display over other apps** when Android opens Settings.
5. The A bubble remains while the foreground notification is active. Say **Artifi wake up** to wake it and **sleep** to ignore ordinary commands while retaining wake phrase recognition. Tap **Stop service** in the notification to turn the microphone off completely.
6. After a phone restart, tap the **Resume Artifi voice** notification. Android blocks apps from silently restarting a microphone foreground service directly from boot.

Voice recognition uses Android's installed speech-recognition service and may require internet depending on the device. Android can stop microphone services under battery restrictions; allow background activity for Artifi if the device offers that setting. The service does not bypass Android permission prompts or battery controls.

## Native features

- The native app uses a loopback-only session and does not ask for the PWA pairing code.
- **History** stores recent voice questions and Artifi replies locally, grouped by the selected workspace.
- **Workspaces** lets you create and switch local project contexts.
- Use **Share a file**, **Take a photo**, or Android's **Share** menu to send a selected image, PDF, or text file to Artifi. Shared content is processed in memory and is limited to 10 MB.
- The microphone and floating A are controlled by an Android foreground service. Use its notification's **Stop** action to turn off listening.

## Update releases

The app checks the GitHub Releases page daily and notifies once when a newer version is available. Android requires the same signing key for every update, so configure these repository Actions secrets before creating a release:

- `ARTIFI_RELEASE_KEYSTORE_BASE64`: base64-encoded release keystore.
- `ARTIFI_RELEASE_STORE_PASSWORD`: keystore password.
- `ARTIFI_RELEASE_KEY_ALIAS`: signing key alias.
- `ARTIFI_RELEASE_KEY_PASSWORD`: key password.

Keep the keystore and passwords private and backed up. Push a version tag in `vMAJOR.MINOR.PATCH` form, such as `v1.0.1`, to build and publish a signed APK. Changing or losing the signing key prevents Android from installing future updates over the existing app.
