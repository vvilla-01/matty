[← Back to Matty](../README.md)

# Building

Requirements: JDK 21 (its keytool makes the ML-DSA key), Android SDK with platform 37.2
(`platforms;android-37.2`) and build-tools 37.

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # minified, unsigned: app/build/outputs/apk/release/app-release-unsigned.apk
```

Android 17 only: `minSdk`, `targetSdk` and `compileSdk` are all 37, like MarkOut. It compiles against 37.2, the newest minor release
of Android 17, because some libraries ask for one after 37.0; the app still runs on every Android 17. Toolchain: AGP 9.5.3,
Gradle 9.9.4, Kotlin 2.5.0, Compose Material 3 (Expressive) 1.5.0.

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
version you left. The sums are written on first download, so they prove that a file is the one
recorded here, not that its author can be trusted.

The listed `aapt2` is the Linux one; on macOS or Windows the first build stops there until the
same command has added that system's own. Sources and javadoc, which only Android Studio downloads,
to show them, are not checked: no build compiles or runs them.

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

Matty's releases are signed with two keys together, in Android 17's hybrid signature (APK
Signature Scheme v3.2): a classical one (RSA 4096) and a post-quantum one (ML-DSA-87). The only
official downloads are the releases of this repository.

With [AppVerifier BG](https://github.com/RoundSalmon4/AppVerifierBG) (`com.roundsalmon4.appverifier`),
a fork of AppVerifier, these three lines are what Matty is checked against:

```
ceo.villa.matty
E5:52:50:BE:A6:69:00:39:B7:84:9E:33:B0:49:08:8E:CB:B9:98:D9:F2:0A:AA:8C:7E:B2:DC:5A:43:63:27:3C
75:78:CB:63:B4:3E:CC:6F:B1:27:64:51:54:F5:22:FB:15:D1:3A:26:08:E4:59:BC:F4:2A:7C:D1:41:86:A9:49
```

The first hash is the RSA certificate, the second the ML-DSA one. Android 17 reads the hybrid
signature and reports the ML-DSA certificate as the app's signer, with the RSA one before it in
its history. AppVerifier BG compares that whole history with the lines you give it, so give it all
three.

- **An installed Matty**: share the lines to AppVerifier BG, or copy them and choose **Paste from
  clipboard** there.
- **A download, before installing it**: copy the lines, choose **Verify APK File**, pick the APK, then
  **Compare with clipboard**.

Under "Verification info" it then says SUCCESS for Matty's releases from 0.1.23 on, and FAILURE when
a hash differs, is missing or is one too many. INVALID HASH FORMAT means the lines were not copied
whole.

The "Hash" and "User" lines above that are about lists, not about these three lines. "Hash" is the
list AppVerifier BG was built with, which comes from
[Privacy Guides' Verified Apps](https://github.com/privacyguides/verified-apps); "User" is the one
you keep in it yourself. NOT FOUND only means that Matty isn't in that list.

With the Android SDK (build-tools 37 or newer), `apksigner verify --verbose --print-certs
matty-<version>.apk` says "Verified using v3.2 scheme (APK Signature Scheme v3.2): true" and
prints the same two SHA-256 digests.

Versions up to 0.1.22 were pre-releases signed with a development key. Later versions do not
install over them: uninstall the old one first.

Matty also looks at itself: once at start, a release build reads Android's record of its signing
certificates, and Settings → Verification says whether it is the official build (the ML-DSA
certificate signing now, the RSA one before it) and shows those certificates' fingerprints. That is
the app's own word, so it catches a careless repackaging and nothing more; a debug build says it is
a development build. For what the app checks of a server's Matty Plugin, and how it proves itself to
a server on Android's word, see [Checking each other](PLUGINS.md#checking-each-other).
