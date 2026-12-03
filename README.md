# Vecentrol Board

Android 13+ app that sends Bluetooth keyboard input to a compatible smartboard or to the computer running it. The app runs on the phone and sends keystrokes to the board's focused field.

## Project files

- `src/app/vecentrol/board/MainActivity.java` handles the interface, pairing controls, permissions, and phone keyboard input.
- `src/app/vecentrol/board/BoardHid.java` registers the phone as a Bluetooth HID keyboard and sends keyboard reports.
- `src/app/vecentrol/board/KeyboardReports.java` defines the keyboard report format and English (US) key mapping.
- `AndroidManifest.xml` and `res/` contain app metadata, icons, and styles.
- `build-apk.ps1` builds and signs a test APK on Windows.

## Build on Windows

Install a JDK 17 or newer and make sure `java`, `javac`, `jar`, and `keytool` are on PATH. In Android Studio's SDK Manager, install **Android SDK Platform 35** and **Android SDK Build-Tools 35.0.0**. The build script looks for your SDK using `ANDROID_HOME`, then `ANDROID_SDK_ROOT`, then the default Windows SDK location. For a custom SDK location, pass `-SdkRoot` followed by its path. You can also pass `-AndroidJar` and `-BuildToolsDir` explicitly.

Open PowerShell in the extracted project folder and run:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build-apk.ps1
```

The script writes and verifies `build/Vecentrol Board.apk`. It generates a local test-signing key on the first build. If you already installed the earlier APK, Android may ask you to uninstall it before installing your locally signed build because the signatures differ.

## Try the app

Open the app on an Android 13+ phone and allow Nearby devices access. Tap **Pair new board**, allow Bluetooth discovery, and select the phone in the board or connected PC's Bluetooth settings. Set the receiving device's physical keyboard layout to **English (US)**. Tap an editable field on the board, type from the phone, and check **Enter**. Tap another field on the board and continue typing on the same connection.

Pairing requires a phone that supports Bluetooth HID device mode and a board or PC that accepts Bluetooth keyboards. The source builds the test app. Real-world pairing and typing still need verification on your hardware.
