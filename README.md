This is a completely ai generated application tailored for the galaxy z fold 8.

# File Commander

A dual-pane file manager for Android, built with Jetpack Compose and Material 3. Designed foldable-first: a single-pane cover-screen layout that expands to a dual-pane workspace with a navigation rail and inspector when the device unfolds.

Browse the whole file system — internal storage, USB OTG drives, and archives — or run in a limited mode that works from the media collections and folders you pick.

## Features

### Navigation & layout
- **Fold-adaptive UI** — single pane on the cover screen; dual panes + navigation rail + inspector unfolded
- **Two independent panes**, each with its own navigation history
- **Navigation rail** — Storage, Bookmarks, Recent, Archives, Analyzer
- **Bookmarks & recent locations** for quick access
- **Sorting** by name, size, date, or extension (ascending/descending)

### File operations
- **Copy & move** files and folders (single or batch)
- **Rename**, including batch rename
- **Create** folders and files
- **Delete** with confirmation; deleted items move to a **Trash** bin you can empty

### Archives & checksums
- **Zip** selections and **extract** archives
- **File hashing** shown in the inspector

### Search & analysis
- **Search** with optional regex and recursive walking
- **Storage analyzer** — size breakdown across folders and files
- **Folder size** computation

### Viewing & inspection
- **Image viewer** with zoom
- **Text viewer** with monospace and wrap options
- **Inspector** panel with file details and hashes
- Typed entry rendering for folders, archives, images, video, audio, text, and other

### Personalization
- **OLED black-first** dark theme
- Optional **Material You** (dynamic color) toggle
- Image thumbnails loaded with Coil

## Architecture

- **MVVM** with a single `AppViewModel` exposing UI state as `StateFlow`
- **Coroutines + Flow** for all I/O, dispatched on `Dispatchers.IO`, with progress reporting and cancellation
- **Storage provider abstraction** — a `StorageProvider` interface with two implementations:
  - `LocalProvider` — direct file API (requires all-files access)
  - `SafProvider` — Storage Access Framework (limited mode)
- **`FileOps`** for high-level operations (copy/move, rename, zip/extract, hashing, search, analysis)
- Compose UI with Material 3

| Layer | Technology |
|---|---|
| Language | Kotlin 2.0.21 |
| UI | Jetpack Compose (Material 3), Compose BOM 2024.02.00 |
| Architecture | MVVM + `StateFlow`, Coroutines/Flow |
| Image loading | Coil 2.5.0 |
| Storage | Direct file API + Storage Access Framework (DocumentFile 1.1.0) |
| Build | AGP 8.2.2, Gradle 8.5, JDK 17 |
| SDK | minSdk 24, targetSdk/compileSdk 34 |

## Permissions

File Commander requests **All files access** (`MANAGE_EXTERNAL_STORAGE`) so it can browse the entire file system.

- **Grant it:** Settings → Apps → File Commander → *All files access* → Allow.
- **Limited mode:** you can continue without full access. The app then works from the photo/video/music collections and the folders you choose manually (via the Storage Access Framework).

The app reads the real OS permission state on launch, so it won't re-prompt you when access has already been granted.

## Getting started

### Requirements
- JDK 17
- Android SDK (compileSdk 34)
- Android Studio (recommended) or the Gradle wrapper

### Build from the command line
```bash
./gradlew assembleDebug
```
The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

### Install on a device
```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

Or open the project in Android Studio and run it on an emulator or device.

## Project structure

```
app/src/main/kotlin/com/example/filebrowser/
├── FileBrowserApplication.kt      # Application entry point
├── MainActivity.kt                # Activity + Compose host, permission gate
├── data/
│   ├── ops/
│   │   └── FileOps.kt             # High-level file operations
│   └── storage/                   # StorageProvider, Local/Saf providers,
│                                  # TrashRepository, FileEntry
├── domain/
│   └── model/
│       └── Models.kt              # Domain models (panes, sort, search, viewer)
└── ui/
    ├── AppViewModel.kt            # Single ViewModel (StateFlow state)
    ├── components/                # NavComponents, InspectorView
    └── theme/                     # Theme (OLED-first + Material You)
```

## License

No license has been declared for this project yet.