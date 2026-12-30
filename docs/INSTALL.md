[← Back to Matty](../README.md)

# Installing Matty

Matty needs Android 17. It talks to any Mattermost server from v9 on, and is tested on v12.

What the front page lists under Matty Plugin needs [Matty Plugin](https://github.com/vvilla-01/matty-plugin) on the
server. The newer its version, the more of it there is, from 4.0.0 on: work hours, free times, holidays and the private GIF
search come with 4.14.0. The newest version needs Mattermost 12.2.

## With Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs Matty straight from this repository and tells you when a new
version is out.

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest).
2. On your phone, tap **Add to Obtainium** on [Matty's front page](../README.md) and say yes in Obtainium.
3. Open Matty in Obtainium's list and tap **Install**.

By hand: add an app in Obtainium and paste `https://github.com/vvilla-01/matty`.

## With the APK

Download the APK from [Releases](https://github.com/vvilla-01/matty/releases/latest) and open it on your phone.

## Notifications

Where the server's Matty Plugin has push notifications on, Matty needs neither Google nor a standing connection: they come
through a UnifiedPush app on the phone, such as ntfy, encrypted end to end. Switch them on in Settings → Notifications.
Elsewhere Matty stays connected in the background instead, which is on from the start.

## Verify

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
