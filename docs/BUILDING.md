[← Back to Matty](../README.md)

# Building

Requirements: JDK 21 (its keytool makes the ML-DSA key), Android SDK with platform 37.2
(`platforms;android-37.2`) and build-tools 37.

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # minified, unsigned: app/build/outputs/apk/release/app-release-unsigned.apk
```

The APK holds WebRTC for phones (arm64) and for emulators (x86_64), both compressed, so it is about 24 MB
to download; Android unpacks the one it needs as it installs.

Android 17 only: `minSdk`, `targetSdk` and `compileSdk` are all 37, like MarkOut. It compiles against 37.2, the newest minor release
of Android 17, because some libraries ask for one after 37.0; the app still runs on every Android 17. Toolchain: AGP 9.5.3,
Gradle 9.9.4, Kotlin 2.5.0, Compose 1.13.1 with Material 3 (Expressive) 1.5.0.

## Checking what the build downloads

`gradle/verification-metadata.xml` holds the SHA-256 of every library and build plugin Gradle
downloads, the indirect ones too. A file that differs, or that is not listed, stops the build
before anything in it is compiled or run. Gradle itself is held the same way, by
`distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`.

So changing a version in a `build.gradle.kts` needs its new sums in the same commit:

```bash
./gradlew -g "$(mktemp -d)" --no-build-cache -PdevDistributor=true --write-verification-metadata sha256 \
    :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :devdistributor:assembleDebug
```

`-g` gives Gradle an empty folder of its own, so it downloads everything again. Without it Gradle
passes over some files it already has, and the next clean build stops on them.

It only adds. Read the diff: every new line should belong to something you meant to change, and an
existing sum must never change, since a published version never does. Take out the entries of the
version you left: `tools/libraries/unused-sums.py <that folder> fix` does, and checks the rest
against what was downloaded. The sums are written on first download, so they prove that a file is
the one recorded here, not that its author can be trusted.

The listed `aapt2` is the Linux one; on macOS or Windows the first build stops there until the
same command has added that system's own. Sources and javadoc, which only Android Studio downloads,
to show them, are not checked: no build compiles or runs them.

## Keeping the libraries at their newest

Every library is kept at its newest finished version, the ones that others bring along too. Those
are raised in a `constraints` block: the app's in `app/build.gradle.kts`, the build tools' in
`build.gradle.kts`. This lists what is behind:

```bash
./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath > app.txt
./gradlew -q :app:dependencies --configuration debugUnitTestRuntimeClasspath > tests.txt
./gradlew -q buildEnvironment > tools.txt
tools/libraries/newest.py app.txt tests.txt tools.txt
```

It always names ten of the build tools' that can't move, and `build.gradle.kts` says why. When one of
the app's own libraries asks for a newer version than a constraint does, the newer one wins, and
the constraint can go.

WebRTC (`org.jitsi:webrtc`) is at its newest release too; its WebRTC code is that of Chrome 155, from
October 2026. Jitsi releases it seldom and at no fixed time, so look with every round of updates:
<https://repo1.maven.org/maven2/org/jitsi/webrtc/maven-metadata.xml> lists the versions, and
<https://github.com/jitsi/webrtc> says what went into them.

Any build of WebRTC will do that has Google's own Java classes, the libraries for `arm64-v8a` and
`x86_64`, and both of them laid out for 16 KB pages (`zipalign` and `readelf -l` say so). What Matty
needs beyond them it puts in itself: the build changes the one call with which WebRTC writes a
stream's sound to Android, and in debug builds the one that reads the microphone
(`app/build.gradle.kts`). `WebRtcCallsTest` fails when a new version has those calls elsewhere. What a
build can play is its own affair: Jitsi's has no H.265, so `StreamDecoders` leaves that out of what
Matty asks for. After a change of WebRTC, play a stream, leave Matty for a minute, come back, stop
it, and join a voice channel, all with a release build.

Raising only what the build tools bring must not change the app: `app-release-unsigned.apk` comes
out byte for byte the same, which is the quickest check there is.

## Release signing

Gradle leaves release builds unsigned; the scripts in `tools/release/` sign them (their
`README.txt` says what each file is):

```bash
tools/release/make-keys.sh <key folder>            # once: an RSA 4096 and an ML-DSA-87 key
tools/release/make-lineage.sh <key folder> clean   # once
tools/release/sign-release.sh <key folder> \
    app/build/outputs/apk/release/app-release-unsigned.apk matty-<version>.apk
```

`<key folder>` is a folder of your own outside the tree. The last command verifies what it signed
and prints the text for AppVerifier BG. The keys, their passwords and the two lineage files live
outside the repository and must be backed up: without
any one of them no update can install over Matty again. A fork signs with keys of its own, and
its builds do not install over the official ones.

The same two keys sign the releases of [Matty Plugin](https://github.com/vvilla-01/matty-plugin),
with that repository's `build/sign-release.sh` (its `docs/building.md` says how), and the app
checks those signatures against the two certificates it holds (`verify/MattyCertificates.kt`). A
fork that signs with keys of its own puts its own certificates there, and its people's servers
list the digest of the first certificate in its signing history (the one Android attests) under
the plugin's **More signing certificates**.

## A local test server

`tools/dev-server/` starts a throwaway Mattermost + PostgreSQL on port 8065 (no Docker or root
needed) and seeds it with users, teams, threads, reactions and DMs. It speaks plain http, so it
works with **debug builds only** — they make a single exception for `localhost`, `127.0.0.1` and
`10.0.2.2`; release builds refuse it. See [tools/dev-server/README.md](../tools/dev-server/README.md).

Push notifications are tried there with a stand-in UnifiedPush distributor, a development-only
app under `tools/dev-server/distributor`. It is part of the build only when asked for
(`./gradlew --offline -PdevDistributor=true :devdistributor:assembleDebug`), never by the tasks
above; [tools/dev-server/README.md](../tools/dev-server/README.md) has the details.

## Project layout

```
app/src/main/java/ceo/villa/matty/
  data/api/        REST client, WebSocket, models
  data/repo/       ChatRepository — the live state of one server
  data/session/    saved servers (Keystore-sealed tokens), device settings
  data/emoji/      Mattermost's emoji set (assets/emoji.tsv)
  data/giphy/      Giphy client for the GIF picker, and the server that asks Giphy in its place
  plugins/         MattyPlugin API, registry, and built-in modules (villanet/)
  push/            UnifiedPush: the connector, Web Push decryption, registering with the server
  service/         background connection + notifications
  ui/              Compose UI: home (rail, panels, lists), chat, picker, profile, settings…
```

## Verifying Matty

See [Installing Matty](INSTALL.md#verify).
