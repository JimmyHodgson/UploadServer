# Upload Server

A small Android library that lets a user send files to your app from a phone
or computer on the same network. It is meant for devices where importing a
file is awkward, such as TVs.

- HTTPS with a self-signed certificate created on the device
- A one-time PIN, shown on your screen
- A built-in upload page, so nothing is installed on the sender's side
- Files are streamed to disk, with progress events

Requires Android 7.0 (API 24) or later.

## Setup

The library is the `uploadserver` module:

```kotlin
dependencies {
    implementation(project(":uploadserver"))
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

## Configuration

| Property            | Default | Meaning                           |
|---------------------|---------|-----------------------------------|
| `destination`       | none    | Directory files are saved in      |
| `port`              | 9443    | Preferred port                    |
| `maxFileBytes`      | no      | Largest accepted file             |
| `allowedExtensions` | any     | Accepted extensions, without dots |
| `idleTimeout`       | 10 min  | Stop after this long unused       |

If the preferred port is taken, a free one is used instead. Always show the
URL from `UploadSession` rather than building your own.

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

- The certificate lasts 800 days and is replaced on a start within 30 days of
  expiry, so browsers warn again.
- Any device on the network can lock the PIN by guessing five times. Stop and
  start the server to get a new one.
- Only IPv4 addresses are offered.
- The upload page is in English.
- Not yet tested against iPhone Safari.

## Development

```bash
./gradlew :uploadserver:ktlintFormat
./gradlew :uploadserver:check
./gradlew :uploadserver:dokkaGenerate
```

To try the sample app on an emulator, forward the port shown on screen:

```bash
adb forward tcp:9443 tcp:9443
```
