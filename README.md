# Upload Server

A small Android library that lets a user send files to your app from a phone
or computer on the same network. It is meant for devices where importing a
file is awkward, such as TVs.

- HTTPS with a self-signed certificate created on the device
- A PIN shown on your screen, or carried in a QR code
- A built-in upload page, so nothing is installed on the sender's side
- Files are streamed to disk, with progress events

Requires Android 7.0 (API 24) or later.

## Setup

Add JitPack to `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

Then add the library:

```kotlin
dependencies {
    val version = "0.1.0"
    val group = "com.github.JimmyHodgson.UploadServer"
    implementation("$group:uploadserver:$version")
    // Only if you want QR codes.
    implementation("$group:uploadserver-qr:$version")
}
```

## Usage

```kotlin
val server = UploadServer(
    UploadConfig(destination = File(context.filesDir, "uploads"))
)

// Events are not replayed, so collect before starting.
scope.launch {
    server.events.collect { event ->
        when (event) {
            is UploadEvent.Progress -> showProgress(event)
            is UploadEvent.Completed -> importFile(event.file)
            is UploadEvent.Failed -> showFailure(event)
            UploadEvent.IdleStopped -> showStopped()
        }
    }
}

scope.launch {
    val session = server.start()
    showOnScreen(session.url, session.pin, session.certificateFingerprint)
}

// Later, when the screen closes:
scope.launch { server.stop() }
```

`start()` throws `IOException` if there is no local network or the directory
cannot be created, and `GeneralSecurityException` if TLS cannot be set up.

Keep one `UploadServer` for the whole process. A second instance started
while the first is running listens on a different port.

## QR code

`session.pairingUrl` is the URL with the PIN attached, so scanning it fills
in the PIN. The sender still taps Continue to sign in.

```kotlin
imageView.setImageBitmap(createQrCode(session.pairingUrl, sizePx))
```

Anyone who can see or photograph the code gets the PIN, just as with the
printed one. To require typing it, encode `session.url` instead.

## Configuration

| Property            | Default | Meaning                           |
|---------------------|---------|-----------------------------------|
| `destination`       |         | Directory files are saved in      |
| `port`              | 9443    | Preferred port                    |
| `maxFileBytes`      | none    | Largest accepted file             |
| `allowedExtensions` | any     | Accepted extensions, without dots |
| `idleTimeout`       | 10 min  | Stop after this long unused       |
| `customCss`         | none    | Extra styles for the upload page  |

`destination` is required. Set `idleTimeout` to `null` to never stop.

If the preferred port is taken, a free one is used instead. Always show the
URL from `UploadSession` rather than building your own.

## Styling the upload page

`customCss` is loaded after the built-in styles, so its rules win. The
simplest change is to override the variables:

```kotlin
UploadConfig(
    destination = directory,
    customCss = ":root { --us-accent: #00897b; --us-radius: 4px; }"
)
```

Variables: `--us-accent`, `--us-background`, `--us-surface`, `--us-text`,
`--us-muted`, `--us-error`, `--us-done` and `--us-radius`. The page's classes
all start with `us-`, such as `us-card`, `us-title` and `us-dropzone`.

The built-in dark theme also sets the color variables. To keep separate dark
colors, put yours inside `@media (prefers-color-scheme: dark)`.

## Permissions

The library's manifest declares `INTERNET` and `ACCESS_LOCAL_NETWORK`. From
Android 17 (API 37), your app must also request `ACCESS_LOCAL_NETWORK` at
runtime, or other devices cannot connect.

## The certificate warning

The certificate is self-signed, so browsers warn the first time. To check
that they reached your device, the user can compare the SHA-256 fingerprint
shown by the browser with `certificateFingerprint`.

## Security

- The PIN has six digits and locks after five wrong guesses. A new PIN is
  made each time the server starts.
- File names with path separators, control characters or a leading dot are
  refused. Characters such as `:` and `?` become `_`.
- An existing file is never overwritten; `a.txt` becomes `a (1).txt`.
- Unfinished uploads are deleted.

The library does not inspect file contents. Treat received files as
untrusted input.

## Limitations

- The certificate lasts 800 days. It is replaced, and browsers warn again,
  when the device's IP address changes or on a start within 30 days of expiry.
- Any device on the network can lock the PIN by guessing five times. Stop and
  start the server to get a new one.
- Only IPv4 addresses are offered.
- The upload page is in English.
- If the app is killed during an upload, a hidden `.upload-*.part` file stays
  in `destination`.
- If a phone can't open the page, check that the browser is allowed to
  access the local network (seen with Firefox on Android).

## Development

```bash
./gradlew :uploadserver:ktlintFormat :uploadserver-qr:ktlintFormat
./gradlew :uploadserver:check :uploadserver-qr:check
./gradlew :uploadserver:dokkaGenerate :uploadserver-qr:dokkaGenerate
```

To try the sample app on an emulator, forward the port shown on screen:

```bash
adb forward tcp:9443 tcp:9443
```

To run the on-device TLS test:

```bash
./gradlew :uploadserver:assembleDebugAndroidTest
apk=uploadserver/build/outputs/apk/androidTest/debug
adb install -r -t "$apk/uploadserver-debug-androidTest.apk"
adb shell am instrument -w \
  com.jimmyhodgson.uploadserver.test/androidx.test.runner.AndroidJUnitRunner
```

`connectedDebugAndroidTest` has reported failure on a Fire TV even though
both tests passed, so check for `OK` in the output above.

## License

[Mozilla Public License 2.0](LICENSE)
