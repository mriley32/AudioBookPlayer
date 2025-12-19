# Matt Player

A modern, Spotify-inspired Android application for playing local audiobooks and MP3 files. Designed for simplicity and ease of use, featuring quick 10-second skip controls and full Android Auto integration.

## Features

- **Spotify-Inspired UI:** Sleek black and green aesthetic.
- **Playback Controls:** Play, pause, and skip forward/backward 10 seconds.
- **Android Auto Support:** Listen to your audiobooks safely in the car.
- **Background Playback:** Keeps playing even when the app is in the background.
- **Notification Controls:** Manage playback directly from your notification tray.

## Getting Started

### Prerequisites

- **Java JDK 17+**
- **Android SDK** (Android 10 / API 29 or higher)

### Building from Source

To build the APK from the command line, use the Gradle wrapper:

```bash
# Clone the repository
git clone https://github.com/mriley32/AudioBookPlayer.git
cd AudioBookPlayer

# Build the debug APK
./gradlew assembleDebug
```

### Running the App

To install and run the app on a connected Android device or emulator:

```bash
# Ensure ADB is connected to your device
./gradlew installDebug
```

## How to Use

1. **Select File:** Tap the "Select Audio File" button to browse your device for MP3 files.
2. **Play/Pause:** Use the central circular button to toggle playback.
3. **Skip 10s:** Use the dedicated skip buttons to jump exactly 10 seconds forward or backward—perfect for catching missed sentences in an audiobook.
4. **Android Auto:** Connect your phone to a compatible head unit to see Matt Player in your car's app launcher.

## Project Structure

- `app/src/main/java`: Contains the Kotlin source code (Jetpack Compose UI and Media Service).
- `app/src/main/res`: Contains icons, colors, and layout definitions.
- `service/AudioPlaybackService.kt`: The core media engine handling playback and Android Auto integration.
