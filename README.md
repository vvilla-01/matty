<p align="center">
  <img src="docs/icon.svg" width="96" alt="Matty's icon: a black chat bubble on a white circle">
</p>

<h1 align="center">Matty</h1>

<p align="center">A native Android app for your own Mattermost server.</p>

<p align="center">
  <a href="https://github.com/vvilla-01/matty/releases">Download</a> · <a href="#verify">Verify</a> · <a href="docs/FEATURES.md">Features</a>
</p>

<br>

<p align="center">
  <picture>
    <source media="(max-width: 600px)" srcset="docs/screenshots/hero-narrow.png">
    <img src="docs/screenshots/hero.png" width="100%" alt="Matty in its black theme: the channel list beside the team rail, a conversation planning a game night with a picture of a sunset, and a profile with a banner, a live stream, the game being played and awards">
  </picture>
</p>

<br>

<h3 align="center">Made for Android</h3>

<p align="center">Written from scratch in Kotlin and Jetpack Compose, for Android 17.</p>

<br>

<h3 align="center">Laid out like Discord</h3>

<p align="center">Teams on a rail, channels to one side, people to the other.<br>An OLED black theme. GIFs, when your server turns them on.</p>

<br>

<h3 align="center">Plugins, on the phone</h3>

<p align="center">Slash commands, buttons and dialogs from any plugin work in the app. <a href="https://github.com/vvilla-01/matty-plugin">Matty Plugin</a>, its companion on the server, has a module of its own: live streams, clips, and who is live and who is in voice. Each server gives the plugin a name of its own, and the app shows that name.</p>

<p align="center">
  <img src="docs/screenshots/villanet-members.png" width="72%" alt="The panel's list of live streams in Matty, and the member list showing who is online, who is streaming, who is playing a game and who is in voice">
</p>

<br>

<h3 align="center">UnifiedPush</h3>

<p align="center">Notifications without Google, and without staying connected.<br>Matty takes them through a UnifiedPush app on the phone, such as ntfy, encrypted end to end.<br>The server needs <a href="https://github.com/vvilla-01/matty-plugin">Matty Plugin</a> 4.1.0 or newer.</p>

<br>

<h3 align="center">Get Matty</h3>

<p align="center">Download the APK from <a href="https://github.com/vvilla-01/matty/releases">Releases</a> and open it on a phone with Android 17.<br>It talks to any Mattermost server, v9 and later; it is tested on v12.<br>For live streams, the server needs <a href="https://github.com/vvilla-01/matty-plugin">Matty Plugin</a> 4.0.0 or newer.</p>

<br>

<h3 align="center">Stay up to date with Obtainium</h3>

<p align="center"><a href="https://github.com/ImranR98/Obtainium">Obtainium</a> installs Matty straight from this repository and tells you when a new version is out.<br><a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22ceo.villa.matty%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fvvilla-01%2Fmatty%22%2C%22author%22%3A%22vvilla-01%22%2C%22name%22%3A%22Matty%22%2C%22additionalSettings%22%3A%22%7B%5C%22about%5C%22%3A%5C%22A%20native%20Android%20app%20for%20your%20own%20Mattermost%20server%3A%20its%20teams%2C%20channels%20and%20direct%20messages%2C%20and%2C%20with%20Matty%20Plugin%20on%20the%20server%2C%20live%20streams%2C%20clips%20and%20voice%20channels.%20Needs%20Android%2017.%5C%22%7D%22%7D">Add Matty to Obtainium</a> on your phone, or add an app there and paste <code>https://github.com/vvilla-01/matty</code>.</p>

<br>

<h3 align="center">Verify</h3>

<p align="center">The only official downloads are the releases of this repository.<br>To check an installed Matty, share or paste these three lines into <a href="https://github.com/RoundSalmon4/AppVerifierBG">AppVerifier BG</a>.<br>To check a download first, copy them, choose Verify APK File there, then Compare with clipboard.</p>

```
ceo.villa.matty
E5:52:50:BE:A6:69:00:39:B7:84:9E:33:B0:49:08:8E:CB:B9:98:D9:F2:0A:AA:8C:7E:B2:DC:5A:43:63:27:3C
75:78:CB:63:B4:3E:CC:6F:B1:27:64:51:54:F5:22:FB:15:D1:3A:26:08:E4:59:BC:F4:2A:7C:D1:41:86:A9:49
```

<p align="center">The first hash is the RSA certificate, the second the ML-DSA one.<br>Versions up to 0.1.22 were signed with a development key. Uninstall those first.</p>

<p align="center"><sub>Releases from 0.1.23 are signed with two keys together, a classical one (RSA 4096) and a post-quantum one (ML-DSA-87).<br>With the Android SDK's build-tools 37 or newer, <code>apksigner verify --verbose --print-certs matty-&lt;version&gt;.apk</code> prints the same two.<br><a href="docs/BUILDING.md#verifying-matty">More on verifying</a></sub></p>

<p align="center"><sub>In the app, Settings › Verification says whether your copy is the official build, whether your server's Matty Plugin is a release signed with the same two keys,<br>and whether that server has checked the app on Android's word. <a href="docs/PLUGINS.md#checking-each-other">What each check shows, and what it cannot</a></sub></p>

<br>

<h3 align="center">Read more</h3>

<p align="center"><a href="docs/FEATURES.md">Features</a> · <a href="docs/PRIVACY.md">Privacy</a> · <a href="docs/BUILDING.md">Building</a> · <a href="docs/PLUGINS.md">Plugins</a></p>

<br>

<p align="center"><sub>Matty is not affiliated with Mattermost, Inc.</sub><br><sub>Public domain, under <a href="LICENSE">The Unlicense</a>. Parts by others keep <a href="THIRD_PARTY_NOTICES.md">their own licences</a>.</sub></p>
