# Experimental Android build

This configuration packages the Qt editor for ARM64 Android tablets (Android 9
and later). It uses the desktop editor interface and the Android AAudio output
backend for score playback. The MIDI module uses Android's MIDI service for
input and output from devices already exposed to the system. BLE MIDI scanning
and its runtime permission flow still need implementation, so Bluetooth devices
that Android has not opened as MIDI devices do not appear in MuseScore yet.
Muse Sounds and cloud integration are not enabled.

Use CMake 3.28 or newer, Ninja, JDK 21, Qt 6.11.2 for Android ARM64 and the
matching host Qt installation. Install the Qt 5 Compatibility, Shader Tools,
and Network Authorization modules with both Qt kits. Install Android NDK r30,
Android SDK Platform 36, and Build Tools 36.0.0. Install the NDK under
`ANDROID_SDK_ROOT/ndk` so Gradle can strip the packaged native libraries.

From the repository root, initialize the submodules and provide the SDK paths
before invoking the build script.

```sh
git submodule update --init
export JAVA_HOME=/path/to/jdk-21
export QT_ANDROID_PATH=/path/to/Qt/6.11.2/android_arm64_v8a
export QT_HOST_PATH=/path/to/Qt/6.11.2/gcc_64
export ANDROID_SDK_ROOT=/path/to/android-sdk
export ANDROID_NDK_ROOT=/path/to/android-sdk/ndk/30.0.16248370
buildscripts/packaging/Android/build.sh
```

The script applies the Android compatibility patch to the pinned Muse Framework
checkout. It can be run again with the patch already applied. You can pass a
build directory as the first argument and additional CMake options after it.
Qt writes the APK to `build/android-arm64/src/app/android-build/MuseScoreStudio.apk`.
The Release APK is unsigned. Sign it with Android SDK Build Tools before
installing it on a tablet.

The Android package uses the experimental ID `org.musescore.studio.experimental`.
