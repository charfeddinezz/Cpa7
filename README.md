م
<div align="center">
<img width="1200" height="475" alt="GHBanner" src="https://ai.google.dev/static/site-assets/images/share-ais-513315318.png" />
</div>

# Run and deploy your AI Studio app

This contains everything you need to run your app locally.

View your app in AI Studio: https://ai.studio/apps/315a6cf6-4931-4418-8fe1-569acc3e712c

## Run Locally

**Prerequisites:**  [Android Studio](https://developer.android.com/studio)


1. Open Android Studio
2. Select **Open** and choose the directory containing this project
3. Allow Android Studio to fix any incompatibilities as it imports the project.
4. Create a file named `.env` in the project directory and set `GEMINI_API_KEY` in that file to your Gemini API key (see `.env.example` for an example)
5. Remove this line from the app's `build.gradle.kts` file: `signingConfig = signingConfigs.getByName("debugConfig")`
6. Run the app on an emulator or physical device
7. If you have already published your app in AI Studio, please [request upload key reset](https://support.google.com/googleplay/android-developer/answer/9842756#zippy=%2Crequest-an-upload-key-reset) in Google Play Console.

## Build a downloadable debug APK

The project includes a Gradle task that builds the normal installable debug APK and copies it to the project root:

```bash
./gradlew copyDebugApkToProjectRoot
```

The resulting file is `app-debug.apk` in the project root. In Google AI Studio, use the file explorer's Download/Export action to download this file; no USB device, ADB, or external upload is required.

## Local data protection

Android cloud backup and device-to-device backup are disabled because local app data may contain account and proxy credentials. Stored data will not automatically transfer to another device.

The in-app browser enables Safe Browsing, blocks mixed HTTP content on secure pages, and denies website location requests by default. Some sites that depend on insecure embedded content or device location may not work.

Starting a campaign now requires at least one enabled task with a valid HTTP(S) URL. The app does not silently enable disabled tasks or create and run default offers; startup failures are shown in the status and log.
