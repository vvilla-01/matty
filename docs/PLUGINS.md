# Plugins in Matty

Mattermost plugins have two halves: a **server** part (Go) and an optional **webapp** part
(React). The official mobile app can't run the webapp half, so anything a plugin draws in the
browser — panels, buttons in the channel header, custom post cards — simply isn't there on a
phone.

Matty handles plugins at two levels.

## 1. Works for every plugin, automatically

These ride on standard Mattermost APIs, so they work for any plugin with no extra code:

| Surface | How Matty handles it |
|---|---|
| Slash commands | `/` in the composer lists commands from `GET /teams/{id}/commands/autocomplete_suggestions`, including plugins' dynamic arguments |
| Message attachments | `props.attachments` render natively — fields, images, colors, footers — with **buttons** and **select menus** that call `POST /posts/{id}/actions/{action}` |
| Interactive dialogs | The `open_dialog` WebSocket event opens a native dialog (text, textarea, select with static/users/channels sources, bool, radio), submitted to `/actions/dialogs/submit` with per-field errors |
| Ephemeral messages | Shown inline, marked "Only visible to you" |
| Bot & webhook posts | Override names and icons are honoured; BOT tags shown |
| Unknown custom post types | The message text and attachments render, with a quiet "sent by a plugin" note instead of "unsupported" |

## 2. Native modules

A native module is a Kotlin class implementing `ceo.villa.matty.plugins.MattyPlugin`. It is
switched on automatically when the server reports the plugin as active (`GET /plugins/webapp`).

```kotlin
interface MattyPlugin {
    val id: String                    // Mattermost plugin id, e.g. "com.example.polls"
    val name: String                  // what the plugin is called, on the Plugins screen
    val description: String           // what it adds, in a short sentence, under the name there
    val icon: Int?                    // its own icon there, a drawable; null: the panel's
    val formerIds: Set<String>        // ids the plugin had before: their /plug/<id>/ links open here too
    @Composable fun panelTitle(): String  // the header button's name, if it can change (Matty
                                          // Plugin: what the server calls it); else panel.title

    val postTypes: Set<String>        // custom post types you draw
    @Composable fun PostContent(post: Post, host: PluginHost)

    val panel: PluginPanel?           // full-screen panel: channel header button + Plugins hub
    @Composable fun panelBadge(): Int // a red count on that header button (Matty Plugin: people live)

    fun onAttach(repo: ChatRepository)
    fun onDetach()
    fun onEvent(name: String, event: WsEvent)   // your custom_<id>_* socket events
    fun onForeground(foreground: Boolean)

    @Composable fun person(userId: String): PersonFacts?        // what you know about a person, for
                                                               // everywhere they are shown (below)
    @Composable fun notice(): String?                          // a standing line on the Plugins screen
                                                               // (Matty Plugin: the server's is too old)
    @Composable fun checks(): List<PluginCheck>                // what you found when you checked, one line
                                                               // each, in Settings, Verification: a row under
                                                               // its title, with a green mark only when
                                                               // passed (what you checked holds)
                                                               // (Matty Plugin: a signed release; this app
                                                               // verified by the server)
    @Composable fun update(): PluginUpdate?                    // a newer release of your plugin, for system
                                                               // admins on the Plugins screen: its line, the
                                                               // page a tap opens (null: shown only), an
                                                               // Install beside it (PluginInstall: the
                                                               // question asked first, and what a yes
                                                               // starts) and why the last install failed
    fun onPluginsShown()                                       // the Plugins screen opened: read again what
                                                               // update() says (Matty Plugin: /access), and
                                                               // forget how the last install ended
    suspend fun lastSeen(userId: String): Long?                // when your server's plugin last saw them
                                                               // connected, in ms (0: never), or null for
                                                               // nothing to say; asked by a profile only for
                                                               // somebody offline who is neither a bot nor
                                                               // the reader, which shows the newer of it and
                                                               // Mattermost's own (Matty Plugin: /people/seen)
    fun checkAgain()                                           // "Check again" in Settings, Verification
    fun ongoing(): Ongoing?                                    // what a switch to another server would end
                                                               // (Matty Plugin: a voice channel, a stream)
    val triesAvif: StateFlow<Boolean>                          // whether the server's admin tries AVIF for
                                                               // pictures: Settings then offers to send
                                                               // photos as AVIF (Matty Plugin: the
                                                               // snapshot's pictures.avif)
    val takesWebpPhotos: StateFlow<Boolean>                    // whether a photo in a message may be a WebP:
                                                               // Mattermost's previews of one are washed
                                                               // out, and something here puts them right
                                                               // (Matty Plugin: the snapshot's
                                                               // pictures.photos). If not, photos go as JPEG
    @Composable fun AdminCard(host: PluginHost)                // cards on the Admin page, for system admins
    @Composable fun AdminUserCards(userId: String, host: PluginHost) // and on one person's page there
    @Composable fun adminNews(): AdminNews?                    // whether something waits there, for the dot
                                                               // beside Server admin
    @Composable fun ProfileExtras(userId: String, host: PluginHost)
    @Composable fun ProfileBesideName(userId: String, host: PluginHost, modifier: Modifier) // something
                                                               // small at the end of the line with
                                                               // their name, on a profile sheet and
                                                               // on your You page (Matty Plugin: their
                                                               // level in a ring)
    @Composable fun ProfileBesideHandle(userId: String, host: PluginHost, modifier: Modifier) // right
                                                               // after their @username on both (Matty
                                                               // Plugin: the icons of the services they
                                                               // connected)
    @Composable fun YourProfile(host: PluginHost)              // what you can change about yourself, on
                                                               // Your profile under your name and
                                                               // pictures (Matty Plugin: your look)
    @Composable fun YouRows(host: PluginHost)                  // rows of its own on the You tab, under
                                                               // Your profile (Matty Plugin:
                                                               // Connected accounts)
    @Composable fun NameBackdrop(userId: String, modifier: Modifier) // behind a member row whose look
                                                               // has a picture (Matty Plugin: it
                                                               // softened under its scrim)
    @Composable fun ProfileBanner(userId: String, host: PluginHost, modifier: Modifier, inView: Boolean)
                                                               // drawn over the 3:1 band at the top of a
                                                               // profile sheet, of the You page and of Your
                                                               // profile (Matty Plugin: the person's
                                                               // banner); inView while it can be seen: the
                                                               // sheet while it is open, the You page while
                                                               // its tab is on screen with nothing over it
                                                               // and Matty in front, and Your profile alike
    @Composable fun ProfileBannerNote(userId: String, host: PluginHost) // a line about that banner, under
                                                               // your name on the You page and over it on
                                                               // Your profile (Matty Plugin: why the last
                                                               // change failed)
    @Composable fun ProfileOver(userId: String, host: PluginHost) // kept while a profile is open, outside
                                                               // its sheet, and by the You page while it is
                                                               // composed, or by Your profile while that is
                                                               // open (Matty Plugin: the crop screen, and on
                                                               // your own the look editor)
    fun checkOutgoing(text: String): String?                    // block a message, with a reason
    fun panelArgsForLink(path: String): Map<String, String>?   // handle {site}/plug/<id>/...
    @Composable fun Overlay(host: PluginHost)                   // float UI over the app (a popout)
    fun closeOverlays()                                        // close what Overlay floats (something
                                                               // shared is to be picked from the list)
    @Composable fun sidebarSection(host: PluginHost, teamId: String): (LazyListScope.() -> Unit)?
                                                               // rows after a team's channel categories,
                                                               // keys starting with your id (Matty
                                                               // Plugin: its voice channels)
    @Composable fun hasMiniBar(): Boolean                      // something to control from anywhere?
    @Composable fun MiniBar(host: PluginHost, modifier: Modifier) // that control: one 56dp pill, which
                                                               // Matty floats above the bottom pills
                                                               // (Matty Plugin: voice while in a call,
                                                               // else the stream with its panel closed)
}
```

Everything has a default, so implement only what your plugin needs.

`person()` is asked for every avatar and every member row, so make it one lookup that only changes
when that person's facts do (Matty Plugin's module keeps a map by user id and subscribes each caller to its one
entry). What comes back is read through `personOf(userId)`:

```kotlin
data class PersonFacts(
    val live: Boolean,             // on the air: a LIVE ring on their avatar everywhere
    val voice: VoiceState?,        // in voice: a mic in their presence badge (Open / Muted / Deafened)
    val activity: UserActivity?,   // "Playing ELDEN RING" under their name in members and DMs
    val holdsStatus: Boolean,      // their custom status is your plugin's badge, not their words
    val level: Int?,               // "Lv N" after their name in post headers and member rows
    val look: PersonLook?,         // their chosen name colour, row background and accent, made
                                   // readable by your server, and whether a picture is behind
                                   // their row (drawn by NameBackdrop)
    val awards: List<PersonAward>, // small pictures after their name, in order, as many as fit,
                                   // each with what a screen reader says of it
)
```

A row with a look's background or picture draws every word on it in the look's `text`, and with
Colorful names on, the name in `nameOnDark` or `nameOnLight` for that surface (dark when its
relative luminance is under 0.18; a picture's scrim counts as its background, or black).

### Talking to your plugin's server

`repo.client` is an authenticated `MattermostClient`. Its `http` (OkHttp) and `token` let you
call `"${repo.client.baseUrl}/plugins/<id>/..."` with `Authorization: Bearer <token>` and
`X-Requested-With: XMLHttpRequest`, exactly like the webapp does with its session cookie.
Mattermost injects `Mattermost-User-Id` for you.

Images from your plugin's routes load through Matty's shared image loader, which attaches the
session token only for the signed-in server's host.

`X-Requested-With` is for the calls your module itself decides to make. A server (or a plugin)
may answer a costly read only with that header, because in a browser a picture in a post can't
carry it. So never put it on anything you load as a picture, a video or a download: those are
addresses somebody else may have chosen. Use `TransportPolicy.mediaHeaders(url, origin, token)`
for them (the token only, and only to the signed-in server); a test in `TransportPolicyTest` lists
the only places that may set the header.

### Registering

Add your module to `PluginRegistry.builtIn`:

```kotlin
val builtIn: List<MattyPlugin> = listOf(
    VillaNetPlugin(c),
    PollsPlugin(c),   // ← yours
)
```

### A minimal example

```kotlin
class PollsPlugin(private val c: AppContainer) : MattyPlugin {
    override val id = "com.example.polls"
    override val name = "Polls"
    override val description = "Vote right from the message."
    override val postTypes = setOf("custom_poll")

    @Composable
    override fun PostContent(post: Post, host: PluginHost) {
        val question = post.prop("question").orEmpty()
        MattyCard {
            Text(question, style = MaterialTheme.typography.titleSmall)
            // …options, votes, a button that POSTs to /plugins/com.example.polls/api/vote
        }
    }
}
```

### Design guidelines

- Use Matty's components (`MattyCard`, `PillButton`, `ChipPill`, `FloatingTopBar`,
  `EmptyState`) and `Matty.colors` so modules match the rest of the app in every theme.
- Treat post props as untrusted hints; fetch authoritative state from your plugin.
- Poll only while your UI is visible; prefer your plugin's WebSocket events.
- Never store secrets the user types; send them once and forget them.

## Matty Plugin's module

`plugins/villanet/` is the reference module, for [Matty Plugin](https://github.com/vvilla-01/matty-plugin)
(id `ceo.villa.matty`), Matty's companion on the server, for live streams. Mattermost lists it as
"Matty". A server gives it a name of its own (System Console › Plugins › Matty › Name and artwork),
which the module shows wherever a person reads it (the panel's header button and title, "Live on
Acme TV", "Acme TV is locked." from a server that named it Acme TV), from `name` in
`GET /api/v1/access`, and "Matty" until the server says. The Plugins screen and words about the
software itself (that it is too old, which release it is) say "Matty Plugin" whatever the server
calls it.
This version works with Matty Plugin 4.0.0 or newer (contract revision 4); voice channels need
4.3.0, the voice server's own mute, the update line, the Admin page's card and a minimum Matty
need 4.4.0, last online and Twitch inside Matty need 4.6.0, the kept top clips need 4.7.0,
levels, looks, the WHIP address, members, voice over TCP, the phone's `bye`, announcements and the
history cleanup need 4.8.0, changing the plugin's settings needs 4.10.0, the reader's own stream
and accounts need 4.11.0, free times need 4.14.0, a bearer token made by the server needs 4.15.0,
the achievement for adding free times needs 4.16.0, and the chat of a stream needs 4.17.0. It covers:

- The client contract it shares with the plugin (the plugin's `contract/README.md`): the app is
  written for one revision of it, says so when the server's plugin is older ("Matty Plugin needs an
  update", with nothing asked of the old plugin) or newer, and its tests decode the plugin's own
  fixtures (`app/src/test/resources/villanet`, copied by `tools/sync-villanet-contract.sh`;
  `VillaNetContractTest` fails when the copies and the plugin's differ, when the app assumes
  something the server didn't send, or when the server sends a field the app neither reads nor
  lists as not read)
- `GET /api/v1/access` (who the reader is, which plugin, its name and its release, and, for this
  session, the app check's verdict and the oldest Matty the server takes, `app.minimum`; for a
  system admin, `update`, a newer release of the plugin), then `GET /api/v1/streams` and
  `GET /api/v1/accounts`, each sent with the tag of the copy in hand so that "nothing changed" is
  a few bytes; kept fresh by the `streams` socket event (whose `payload` is a JSON string), one
  round of reads at a time (never two within two seconds), and a 30 s conditional safety poll only
  while one of its screens is open
- Who is live, in voice and wearing the plugin's badge straight from the snapshot's `people` index:
  the app never works those out from the cards or the voice roster
- The bearer-token unlock (`POST /api/v1/me/link`), with the plugin's own refusal wording
- A bearer token the server makes (**Set up streaming**, from plugin 4.15.0). What is offered follows
  `publishKey` in `/access` and nothing else, neither the plugin's version nor `whip`: an older plugin
  sends none, and everything stays as it was (`VillaNetMember.kt`)
  - `canMake`, for a reader with no stream linked: a second button beside the token form (`LinkForm`),
    which sends `POST /api/v1/me/publish-key`. The server asks Broadcast Box for a while (it gives up
    after 45 s), so the call runs on the session's scope and outlives the page. Its answer is a link's,
    without the address to stream to, so `/access` is read before the lock opens. Then the page "Your
    stream and accounts" opens at the token: at once from whatever of the module's is on screen, or else
    the next time that is, with a notice meanwhile. The `streamKey` in the answer is not read. A refusal
    shows the server's sentence where a refused token's stands, and one that ends the offer (`off`,
    `blocked`, `guest`, `linked`, `not_made`) has `/access` read again
  - `made`, for a reader whose linked stream was made there: the address and the token on that page
    (`BearerTokenUi.kt`). The token is a password. `POST /me/publish-key/show` or `/new` is sent only
    for a press on Show, Copy or Make a new one, and the answer is held in the memory of the open page
    alone (`TokenCard`, above the page's rows, so that scrolling ends nothing): for 15 seconds at most,
    never in saved state, a log, a notice or an address, and dropped when Matty leaves the front, the
    row the screen or the page closes. Both run on the session's scope, and what comes back for a page that
    has gone is dropped; for `/new` a notice then says that there is a new token, or why there isn't. The window is kept out of
    screenshots while it can be read, and every copy of it carries `ClipDescription.EXTRA_IS_SENSITIVE`.
    `VnBearerToken` is no data class, so that its `toString` can't have the token in it
  - `replaced`, beside `made`: a card on the Live tab and on that page. The server takes it back with its
    first answer that has the new token, and also says it in that answer (`replaced` of `/show`). The app
    goes on until the token really was shown or copied, and on the open page for as long as it is open.
    Where the answer to `/new` was lost, it says that the token may have been replaced
- Push notifications, from plugin 4.1.0 and only while `push.state` in `/access` is `on`
  (`push/PushCenter.kt`, not this module: it works for every saved server, not only the one on
  screen, through a one-off client for that server). At every app start for each saved server,
  and for the server on screen whenever Settings comes back to it: `GET /api/v1/access` for the
  key, then `GET /api/v1/me/push`. `PUT /api/v1/me/push` (`{endpoint, p256dh, auth, key}`) with
  each new UnifiedPush address, when the server answers `none` or `refresh`, once when it reports
  `refused` or `failing` (not again by itself until it answers `confirmed` or `refresh`, or a new
  address goes: the same address given again by the UnifiedPush app, or the server's `none` once it
  let that registration go, is the same try), and for Settings' **Try again**; an address the server refuses with
  `400` is not sent again until the UnifiedPush app gives another, push is set up again, or
  **Try again** is pressed. `POST /api/v1/me/push/confirm` with the `hello`
  push's nonce; with no `hello` 45 s after `pending`, `GET /api/v1/me/push` again, and the same
  address goes again (twice more at most) only while the server has not confirmed it. `POST
  /api/v1/me/push/test` for Settings' **Send a test**. `DELETE /api/v1/me/push` when push is
  switched off, when the UnifiedPush app stops delivering or is removed, and just before a
  sign-out ends the session (that one is tried once: the ended session stops the pushes anyway).
  Any other DELETE stays owed until the plugin answers it (a `404`, which is Mattermost's while
  the plugin is not running, does not settle it); a PUT or confirm the plugin does not take (no
  network, a limit, a `404`, `app_unverified`, `app_outdated`) is owed too. What is owed is sent
  at the next app start (a DELETE also while push is off), when the network comes back after an
  app start, once the app check passes, and once a server closed to this version (see A minimum
  Matty) opens again; while it is closed, nothing but the DELETE is sent to it. An owed PUT or
  confirm is also sent, and a server that could not be asked is asked again, when Matty comes back
  to the front (at most once in 30 s a server); then a saved server that offers push (or has not
  said yet), with no registration and not stopped by the UnifiedPush app (it stopped delivering,
  or was removed), is registered as well, while the UnifiedPush app takes registrations. An owed
  PUT or confirm is also sent again by itself while Matty runs (not for `app_unverified` or
  `app_outdated`): after the server's `retry_after_ms` when it names one, else after 30 s, then twice more, the wait doubling, ten
  minutes at most. An owed DELETE goes before that server is registered again, and while it cannot
  be paid the server counts as not reached. The pushes themselves (`message`, `clear`,
  `hello`, `test`, `ended`) are decrypted and read on the phone without connecting to the server.
  An `ended` push takes that server's notifications off at once, then asks `GET /api/v4/users/me`,
  and after a `401` asks once more a second later: only Mattermost's own `401` (its error, with an
  id) both times signs that server out; an answer for the person signed in gives the registration
  back (`GET /api/v1/me/push` then says `none`, and the address is PUT again); anything else (no
  answer, a `401` page from something in front of the server, another status) leaves the server
  to be asked again when Matty comes back to the front or the network comes back, and at the next
  start. What Settings shows is under [Push notifications](#push-notifications)
- WHEP playback: receive-only audio+video transceivers, no ICE servers, an ICE-restart offer
  with stereo Opus, POSTed to `/api/v1/whep` with `X-Stream-Handle`. Always both, even for a
  stream that is only being listened to: with Matty minimised the picture is switched off on the
  app's side, never by offering the sound alone. For that the offer and the answer are gone
  through again on the phone, first with another picture in place of the stream's (so that WebRTC
  keeps nothing of it) and then with the picture's section at rest; nothing is sent to the server
  (`WhepPlayer.switchPicture`; `StreamWatch` decides when). Nothing of the picture is decoded then,
  and back in Matty it is there with the next key frame. H.265 isn't offered, as the app's WebRTC
  can't receive it: such a stream plays for its sound, and "Matty can't show this stream's picture"
  stands over its still (`PictureWatch`). A stream that never connected,
  on a phone that keeps Matty from the local network, whose answer names only local addresses, or one
  on the network the phone is on, says so with **Allow** (`LocalNetwork.inTheWayOfMedia`)
- The chat of a stream, from plugin 4.17.0 and only for a stream that carries `chat`
  (`StreamChatDesk`, one for the app; `StreamChatLogic` puts reads and events together). Its
  messages are posts in a channel nobody is a member of, so Mattermost's own API is never asked
  about them, and none of them reach the app's conversations, unread counts or notifications.
  `GET /api/v1/stream-chat?handle=` (with the `ETag` it has) is asked as the chat comes into view,
  every 30 seconds while it is there, and when Matty or its connection comes back: that is also how
  the server knows who is looking, and the `stream_chat` event goes only to them. Folded away,
  covered by another tab or with Matty in the background nothing is asked. Messages are sent with
  `POST` and a `pending_post_id` of the phone's own, so the row that is on its way becomes the
  message whichever of the answer and the event comes first; `PUT`, `DELETE` and `POST
  /stream-chat/reaction` change them. The `ETag` is let go of once anything changed what it stands
  for, so that the next answer is the whole chat. The messages are kept in memory only and dropped
  with the stream; their pictures go through the app's picture cache like any others. **Mention** on a
  profile opened over the chat writes into the chat's own box (`MattyPlugin.messageBox`), and not into
  the channel that was open before the panel.
  From 4.18.0 each message in a 24/7 channel's chat can be deleted 24 hours after it was sent while the
  chat goes on. `lasts` in the answer says so, for the words in an empty chat; the messages go by the same
  `deleted` in the event as any other. Somebody who is changing one just then keeps what they typed, as a
  new message to send.
  The streamer's switch is `PUT /api/v1/me/stream-chat`, shown while their own `/me` carries
  `streamChat`
- In voice, Up next (join plans), boards, 24/7 channels, watcher faces
- Voice channels, from plugin 4.3.0 (`VoiceSession`, one for the app; what it does is decided by
  the pure `VoiceCore`): the roster is the snapshot's `voice` object (`channels` in tree order,
  `people` with `session`, `channel`, `muted`, `deaf`, `phone`), turned into channels with their
  people by `voiceRoomsOf`, with this phone's own seat placed at once from the join's answer.
  Talking only while `voice.talk` in `/access` is `on`. A join is one WebRTC connection to the
  plugin, audio only: the microphone's section (`sendonly`, Opus, with the
  `ssrc-audio-level` header extension), four `recvonly` sections (one per voice the plugin passes
  on at once) and the data channel `voice`, POSTed as `{channel, muted, deafened, sdp}` to
  `/api/v1/voice/join`, whose answer is the server's SDP with its candidates and this phone's
  `session`, `channel` and `name`. `POST /api/v1/voice/move`, `/voice/state` (one at a time, the
  newest winning; a tap sends its state again, even when it is what was last sent, when what was
  shown before it was the voice server's word and not what was asked; before a join the request
  still out from an earlier attempt is waited for, two seconds at most, and then given up and
  cancelled on the wire (over HTTP/2 that ends the request, not the connection); one already on
  its way may still reach the server after the join, and the
  voice server's word then shows it) and `/voice/leave` (sent again after 1, 2 and 4 s, in the
  app's scope, while nothing answers or the server asks to wait, and given up, on the wire too,
  when the person joins that server's voice again; to a plugin of 4.8.0 or newer the phone first
  says `{"type":"bye"}` on the data channel `voice`, which ends the session at once). The join
  has a call timeout of its own, 30 s; once answered, its connection has 25 s to come up, and a
  join nothing answers is given up after 40 s. Only UDP candidates are offered, unless `/access`
  says `voice.tcp` (4.8.0 and newer, while the server takes voice over TCP): then TCP candidates
  too. The server speaks on the data channel: `talking` (who is
  heard), `self` (this session's channel, whether the voice server's admins muted or suppressed
  it, and, from 4.4.0, `selfMuted` and `selfDeafened`, the voice server's own word for this
  session's mute and deafen; missing is false) and `end` (the session is over, with its
  sentence). The person is shown muted when they asked for it, or when `selfMuted` says so and two
  seconds have passed since they last changed what they want or the join was answered (so a tap
  shows at once); deafened likewise. A tap on the microphone or the headphones acts on what is
  shown, and the own green ring shows only while not shown muted. While the voice server's admins
  mute or suppress the session (`self`'s `muted` or `suppressed`), the own tile and the microphone
  show it muted, as the others hear it, and the own ring stays off; a tap still changes the
  person's own mute. The recording and the speaker follow what was asked. A connection that fails, is disconnected for 5 s,
  or whose data channel closes without an `end` (or with `end: mumble`) joins again by itself after
  1, 2, 5 and 10 s, then every 15 s, never sooner than a refusal's `retryAfterMs` (ten minutes at
  most), while there is a network; `429`, `503` and other server errors (5xx), a `404` without the plugin's own
  `not_found` (Mattermost's answer while the plugin is not running, as while it restarts), or no
  answer at all, are waited out the same way, and every other refusal stops with the server's
  sentence. With no network at all (the default network lost and no other there), a connected or
  connecting session, or one whose join again is on its way, counts as lost at once and joins
  again once a network comes. When the default
  network becomes another one while connected (Wi-Fi to mobile data and back), the connection is
  made again at once; the first network named after the watch starts, and the same one named
  again, are no change. While a link is disconnected and its 5 s run, the voice screen, the bar and
  the notification say "Reconnecting…" and nobody is shown talking, the person included; a link
  that comes back says "Voice connected" again and shows who the server last named as talking. While a join refused `429`, or `503` with a sentence, is waited out, the voice screen
  shows that sentence over its controls, until the join is tried again, voice connects or the
  person leaves. After two attempts in a row whose join was answered and whose connection never
  came up, it shows "Can't reach the voice port of <server>. The network may block it." there
  while the tries go on (a connection, another default network, or leaving and joining again
  start that count again; a refusal, no answer and a lost network neither count nor end it), or,
  where Android keeps Matty from a local network the answer's addresses are on, that Matty needs
  the permission, which a tap asks for (once it is given the count starts again and the next try
  goes at once, unless the server asked for a wait), and
  after about two minutes of such attempts voice fails with that sentence and tells the server it
  left (`POST /voice/leave`, tried again as a leave is), so the person does not stay in the
  channel. Whatever keeps the connection away, voice is given up after 30 minutes in a row without
  one: it fails with "No connection for 30 minutes, so Matty stopped trying.", without the leaving
  sound, and the server is told in the same way. The time runs from the loss (or from a join's
  first try that failed), through every try and every wait, until voice connects.
  A second WebRTC factory for voice (`VoiceRtc`: voice attributes, mono,
  WebRTC's own echo canceller, noise suppressor and gain control) is made when a call starts and
  released when it ends; the streams' factory is not touched. Mute stops the recording
  (`setAudioRecording(false)`, so the microphone is really let go), deafen silences the output
  (`setSpeakerMute`). The call holds audio focus (a playing stream stops, as for any other audio;
  a phone call deafens and mutes until it ends), call mode, and the output through
  `setCommunicationDevice` (`VoiceAudio`), and `VoiceService` keeps it going minimised (type
  `microphone|mediaPlayback` when the microphone is allowed as it starts, `mediaPlayback`
  otherwise). Leaving the server leaves voice first
- Voice channels on screen, Discord's mobile voice in Matty's own pieces: a "Voice channels"
  category after a team's channel categories (`sidebarSection`), each channel the server shows
  (from 4.4.0 its admins may show only some, with **Channels to show** in System Console › Plugins
  › Matty › Mumble; the plugin then tells the app nothing of the others, a shown channel whose
  parent is not shown starts the tree at depth 0, and a phone moved into one of those by the voice
  server stays connected and is in "Voice"; the app joining again there is not refused while its
  session still waits for it, 45 seconds after the phone's connection went, and after that the
  channel is refused like any other that is not shown, and voice stops) in tree order with
  the people in it (their account's picture and name when they have one here; muted, deafened and
  phone marks; a green ring while they speak, known in this phone's own channel); a tap opens the
  channel's sheet (who is there, the microphone to join with, and Join voice, or Move here from
  another channel), composed from `Overlay` beside the microphone's permission request, and the
  "In voice" row of the panel opens the same sheet. The voice screen is a page of the panel's
  route (`Route.Plugin(id, mapOf("voice" to "1"))`, which the notification opens too): tiles,
  and one pill with Mute, Deafen, the output (a small picker) and Leave. While in voice the bar
  shows the call in place of the stream. All of it only while the snapshot names voice
  channels; the join controls only while talking is on and the reader may watch (linked or let
  in), with "Unlock <name> to join voice." in their place otherwise. Four short sounds
  (`VoiceSounds.kt`, from `res/raw`, made by `tools/sounds/make-voice-sounds.py`) play on the
  call's own output (voice communication) while **Voice sounds** is on (Settings › Voice): two
  rising notes on the first connection of a join and on your own move, two falling ones when you
  leave or voice ends for you (not after a join that never connected, nor when voice is given up
  after 30 minutes without a connection; played before the call's audio is let go), one high note when somebody joins your channel and one lower note when
  somebody leaves it (compared by person, by account or else by name, against a baseline taken
  again, silently, whenever your channel changes, the voice server's `connected` flips, the
  snapshot goes or the call is not up; no session of your own account counts), never while you
  are deafened and at most one every 300 ms
- Clips: grid, playback in ExoPlayer (skipping `leadMs`), a thumbs-up pill under the video (the
  icon and the count, as wide as its content and at least 64 dp; a screen reader hears "Thumbs up,
  N"), sharing to a channel. New keeps the server's order; Top orders by upvotes, then by `top` (1
  before 2 before 3), then newest first, then id
- A clip the server shares by itself as it is published: while `snapshot.clips.shareNew` is true the
  editor says so, and the answer's `sharedTo` or `notShared` is said once it is published. When that
  answer is lost they are read from the published draft in `GET /api/v1/clips/drafts`. The app posts
  nothing itself, and nothing is gated on the plugin's version
- The clip viewer: under the video are the clip's name, "Alice · clipped by Bob", the thumbs up in
  the middle and three dots (`ClipMoreSheet`), and nothing else, so that the thumbs up is what
  stands out. Behind the dots are the clip's length, age and end, what was on, the stream's title,
  Share, Download with the clip's size, Report and Delete, each only for whoever may. Its video has
  no media3 controller (`VideoControls.PlayPause`), only one round play and pause button in the
  middle, shown while the clip is paused and for 2 s after a tap while it plays. At the end the
  player goes back to `leadMs` and pauses there with the button showing. A tap anywhere outside the
  card, Back or Escape closes it; TalkBack hears the clip's title as the pane's title, has a Close
  action, and hears Play or Pause on the video. The video is drawn through a TextureView, so the
  card's rounded corners round it. A video that won't play leaves the rest of the card as it was
  (the title, the streamer line, the thumbs up and the dots), and only the video says "This clip
  didn't load" with **Try again**. Videos in chat keep media3's own controller
- The three most upvoted clips, from plugin 4.7.0 and only while its admins have **Keep the 3 most
  upvoted clips** on: a clip the server keeps carries `top` (1 to 3) and `expiresAt` `0`, and its
  tile shows a trophy badge "Top 1" to "Top 3" (a screen reader hears the words). While
  `snapshot.clips.keepTop` is true the list says "The 3 most upvoted clips are kept." under New and
  Top. Nothing is gated on the plugin's version: the fields are there or not
- Downloading a clip (`ClipDownload.kt`), when the clip says `canDownload` and the reader is linked:
  **Download** behind the viewer's dots asks `POST /api/v1/clips/download-ticket`, takes only the
  ticket `t` from its `url` and asks `<the plugin's base>/api/v1/clips/download?t=` itself, with the
  session token only and no redirect followed by the client; the `303`'s `Location` is resolved
  against the address that answered and followed only when it is that same route, with `d`, on the
  exact same origin. The file goes into the phone's Movies/Matty (MediaStore, pending until whole,
  no permission asked) under the name the server's `Content-Disposition` gives, made a safe file
  name. A ring round the dots shows how far it has got (its row says the percentage, and a tap there
  stops it), then "Saved to Movies/Matty."; a refusal shows "Couldn't download the clip: " and the
  server's sentence. It goes on when the viewer closes; a sign-out stops it and deletes the
  unfinished file
- Reporting a clip, when the clip says `canReport` and the reader is linked: a row behind the
  viewer's dots asks first, then sends `POST /api/v1/clips/report?id=`. "Reported. The admins will
  take a look." follows, and the row stays, says "Reported" and is off, as it is for a clip that
  comes with `reported`; a refusal shows "Couldn't report the clip: " and the server's sentence
- Last online, from plugin 4.6.0 and only while `/access` says `lastSeen` (the admins' **Show when
  people were last on**): a profile of somebody offline who is neither a bot nor the reader asks
  `GET /api/v1/people/seen?id=`, and "Last online" says the newer of its `seen` and Mattermost's
  `last_activity_at`. Any refusal or no answer leaves Mattermost's
- From plugin 4.8.0, `/access` may say more, each field read only when present:
  - `whip`, the address streaming software publishes to: while it is an https address with a host
    and nothing after its path, and the reader may watch (linked or let in), the More menu shows
    "Stream to" with the address under it, and a tap copies it
  - `everybody` and `can`, for a reader let in because the server lets every member in (`access`
    stays `letIn`): the More menu says "Member" (a reader let in by the list sees "Watch only").
    The clip's thumbs up and its card's pill vote only for a linked reader or one whose `can`
    holds `vote`, and Join on a plan shows only with `join`; the clip's own `canVote` still
    decides. With `awards`, they may choose which of their awards show beside their name. Words in `can` that
    Matty has no use for are left alone
  - Every reader let in, by the list or by that setting, has **Link my stream** in the More menu:
    the dialog "Link Stream" with the lock screen's token form, which closes once the link succeeds,
    or once the server has made them a stream (above)
- Levels and profile looks, from plugin 4.8.0 and each only while the snapshot carries its word
  (`levels`, `looks`: the admins have them on). `GET /api/v1/levels` and `GET /api/v1/looks` are
  read with the tag of the copy held (`If-None-Match`; a `304` keeps it): at once with no copy
  (after a read that failed, not again before 15 s, doubling to at most 2 minutes while reads
  keep failing, and then a random moment within 3 s later), a
  random moment within 3 s after the snapshot's word moves when there is one, on coming back to
  the front when it moved meanwhile, and when a profile or the Boards tab opens and the copy is
  behind. Neither is kept on the device. Everybody listed has "Lv N" after their name in post
  headers and member rows, and any other account that is neither a bot nor a guest "Lv 0"; a
  profile's level asks `GET /api/v1/levels/person?id=` as it opens and whenever the levels
  move while it is open. The Boards tab has a Chat board from `chat` and `chatTotal` in `/boards`,
  with "Top 10 of 25" under it when it shows fewer than everybody. **Your look** on Your
  profile sends `PUT /api/v1/me/look` (`DELETE` clears it: **Reset** sends that, and then the
  picture's own `DELETE` when there is one). Before Save, the preview shows a
  choice in the colours the server will save, worked out as the plugin's `deriveLook` works them
  out (`VillaNetLookColors.kt`): a background no text could be read on, with a picture over it or
  not, is drawn in the nearest shade where one can (`background`, darker or lighter), and the
  editor opens on it as it was chosen (`chosenBackground`). With a picture behind the name, the
  preview's scrim is the background as it will be drawn. A plugin before 4.11.1 refuses such a
  background (`bad_look`), on Save and when a picture is sent over a saved one: the app then sends
  it the shade, and the picture again.
  The picture behind a name is offered only while the snapshot's `looks.pictures` is
  true, and goes up as a banner does (`POST /api/v1/me/look/picture`: a still of at most 600
  by 100 cut on the phone, or a GIF of at most 1 MB with `?crop=`; `PUT
  /api/v1/me/look/picture/crop`; `DELETE /api/v1/me/look/picture`). It is loaded from `GET
  /api/v1/look/picture?user=&v=`, softened by a blur of 1 dp (its standard deviation) under a
  scrim of the person's background (black with none) at 0.7, and a GIF there moves only while its row is on screen, Matty is in
  front and **Hold member list pictures still** is off. A system admin has **Remove look**
  behind the ⋯ on the banner of somebody else's profile (`DELETE /api/v1/admin/look?user=`), beside
  **Remove banner**
- What pictures are sent as, from the snapshot's `pictures` (plugin 4.12.0): a still banner and a
  still behind a name go as a WebP while `pictures.types` has `image/webp`, and to a plugin without
  the word as before, a JPEG (a banner with see-through parts a PNG). `pictures.photos` is for photos
  in messages, which go to Mattermost: it names `image/webp` where the plugin puts Mattermost's
  washed-out previews of a WebP photo right, and is the module's `takesWebpPhotos`; without it they go
  as JPEG. `pictures.avif`, there only
  while an admin tries AVIF, is the module's `triesAvif`: with it Settings, Chat offers **Send
  photos as AVIF (test)**, for photos in messages only. Nothing goes to the plugin as AVIF. Stills
  and clip pictures are asked for with `image/avif` in `Accept`, which the plugin answers with its
  own AVIF copy during that test, and with what it has otherwise
- Twitch inside Matty, from plugin 4.6.0 and only while the snapshot says `twitchEmbed` (the
  admins' **Play Twitch streams inside Matty**): a tap on a Twitch live (the live list, a
  profile's card) opens the Twitch screen, a page of the panel's route
  (`Route.Plugin(id, mapOf("twitch" to <login>))`), which asks `POST /api/v1/twitch/watch`
  `{login}` and loads the player's page only when the answer's `parent` is the host of the app's
  own server base; it takes only the ticket `t` from `url` and loads `<the plugin's
  base>/api/v1/twitch/player?t=`, and each new player asks again. The WebView has JavaScript, DOM
  storage and third-party cookies (for it alone) on, file and content access, mixed content,
  windows of its own and any JavaScript interface off, and uses the wide viewport, so the page's
  own viewport sets its width and scale; a navigation of the page away from that address goes
  outside with `ACTION_VIEW` when it is https and nowhere otherwise. Opening it stops the plugin's own stream and tells voice a stream
  is starting; closing it, minimising Matty or the player's renderer dying (then "The player
  stopped." with **Try again**) ends it. A refusal shows "Couldn't start the player: " and the
  server's sentence. Otherwise, and with an older plugin, a tap opens `https://www.twitch.tv/<login>`
  in OpenTubeX when it is installed (unless that is off in Settings), else with `ACTION_VIEW`, so the
  Twitch app takes it when installed (a Custom Tab only when nothing else can)
- Kept on the device (with the messages, under "Keep recent messages"): the boards (with
  everybody's awards) and the banners as last answered, with their tags, in one encrypted file
  in the server's own chats folder, written about 1.5 s after a change. They go on the shelves
  only after the first `/access` that lets the reader read (configured, neither locked nor
  unknown, the plugin in step, the server not closed to this version), as never read, so the
  first look asks the server with the kept tag. The accounts (Steam) and the snapshot are not
  kept
- Load ahead (Settings › Chat), in the round after `/access`, only while Matty is in front: the
  boards and the banners when their copies are due by their own rules, and, for a reader who may
  watch, the clips list when it is behind, then its thumbnails into the image cache
- `custom_villanet_clip` / `custom_villanet_plan` cards, batched `/clips/cards` lookups; a clip
  card pops the clip out over the chat (`Overlay`) instead of leaving for the Clips tab; links
  under the plugin's earlier id, `ceo.villa.villanet`, open as the new ones do. A card reads
  expired once its `expiresAt` has passed, and never while it is `0`, as a kept clip's is; a kept
  clip's card carries the same Top badge as its tile. A clip's card shows its length in a small
  badge at the bottom right of the picture, when the clip has one
- What a reader has of their own, each in a feature of its own beside the module
  (`VillaNetFeature.kt`: it is told of the server attached and left, of `/access`, the snapshot,
  `/me` and the socket's events, and drops what it holds when the server is left):
  - the page "Your stream and accounts" (`Route.Plugin(id, mapOf("you" to "1"))`), from plugin
    4.11.0: `GET /api/v1/me?key=no`, which leaves the stream key out. Matty asks no older plugin for
    `/me`, has no field for the key, and a test holds it to both. `GET`/`POST /me/profile` for the
    title, `PUT /clips/streamer` and `POST /clips/wipe` for clips of the stream
  - its connected accounts are also a page of their own (`mapOf("you" to "accounts")`), which a row on
    the You tab opens (`MattyPlugin.YouRows`) while `GET /accounts` says that a service is on, or
    `/me` that Twitch is (before plugin 4.14.0 the first doesn't know of it)
  - connecting Twitch, Steam and Hytale (`ConnectScreen.kt`): `POST /{service}/app-connect` says which
    address to open and where the service comes back to; the WebView never loads that last one, and its
    query goes to `POST /{service}/app-finish`. The first address must be the service's own host over
    https, and the last one the plugin's callback at the address Matty is signed in at, with the same
    scheme, host, port and subpath: a server used under another address than its Site URL can't connect
    them in Matty, and the page says at which address it can
  - awards (`GET /awards/mine`, `POST /awards/display`, `GET /achievements/mine`), clips in the
    making (`/clips/drafts`, `/clips/draft`, `/clips/draft/publish`), plans (`/schedule`, with titles from
    `/media/search`), what is on (`/nowplaying`), and the soundboard (`/sounds`), whose sounds are made
    on the phone (`SoundCodec.kt`, `SoundPacking.kt`): at most 6 seconds of mono Opus at 48 kHz, held
    to the plugin's own rules before it is sent. It is encoded at a constant 40 kbit/s, and at a
    variable 32 or 28, which is about a fifth smaller, where that sounds as good: Android's encoder
    codes more of a sound as speech the fewer bits it has, and can't be told that it is music
    (`soundsAsGood`). The plugin's times stay on its own clock, which its answers and events tell
    (`clockAhead`), so that a wait is as long here as there; the bars are drawn from that clock on
    every frame
  - when everybody is free (`FreeTimesFeature.kt`), from plugin 4.14.0, whose snapshot then carries
    `freeTimes`, for a reader who is linked or may join plans. `GET /free-times?zone=` as Plans opens
    and whenever `freeTimes` or `schedule` in the snapshot moves while it is open (and every five
    minutes while nothing was read, or a time it said has passed), and with `&at=` and `&plan=` 300 ms
    after the last change of a time in the plan editor, or of those two, where a question that is
    overtaken is cancelled on the wire. The server works it out and the app only words it
    (`FreeTimesLogic.kt`, the contract's words). The reader's own free times are the page
    `Route.Plugin(id, mapOf("hours" to "1"))`: `GET`, `PUT` and `DELETE /me/hours`, held in memory
    while it is open and never written down. The page asks when somebody **is** free, with a week to
    press or exact times, and the plugin keeps `shifts`, when they are **not**: `FreeWeek.kt` turns
    the one into the other and back, by the contract's rules, whose every case (`free-weeks.json`)
    `FreeWeekTest` goes through. The word "work" is nowhere on it: asked for their work hours, people
    typed in the times they are free. A plugin older than 4.16.0 still says it when it can't read or
    save them, and there it is replaced
- LIVE rings on streamers' avatars and a "Live on <name>" card with **Watch** on their profiles
- The composer guard that refuses a bare Broadcast Box token
- The three checks below, through `checks()`
- A newer release of the plugin, through `update()` (`plugins/villanet/PluginInstall.kt`), below
- A minimum Matty, below

### A newer Matty Plugin

From 4.4.0, while the server's admins have **Look for updates** on (System Console › Plugins ›
Matty › Updates), `/access` names a newer release to a system admin: `update {version, url,
install}`. When its version is newer than the one running, the Plugins screen says under the
plugin "Matty Plugin 4.5.0 is available". A tap opens the release's page, which the app builds
itself (`https://github.com/vvilla-01/matty-plugin/releases/tag/v4.5.0`) and opens only when the
server's `url` is exactly that; otherwise the line is only shown. No address is ever printed.
Opening the Plugins screen reads `/access` once, in a round of reads paced as every round is, so
the line says what the server says now.

When `install` is true (the plugin is a signed release, the release has this server's bundle, and
Mattermost takes plugin uploads), a button **Install** is beside the line. A tap asks "Install
Matty Plugin 4.5.0?" ("<server> restarts the plugin, which ends voice through Matty for a few
seconds.", **Cancel** and **Install**). Then the app leaves its own voice session on that server,
and the line shows each step:

- "Getting the update…": `POST /api/v1/admin/update/bundle`, whose answer is the bundle the plugin
  downloaded and checked (both signatures, every file). It is streamed into a file in the app's
  cache folder, at most 64 MB; the answer may keep the app waiting up to three minutes for its
  next bytes, and the whole request is over within four minutes (the plugin's own download gives
  up after two). Only a whole bundle goes on: at least one byte, and as many as the answer said
  (otherwise "Couldn't get the update. Try again in a moment."). The plugin's version of the bundle
  (`X-Matty-Update-Version`) must be the one the question named: otherwise nothing is uploaded, `/access` is read again so the line offers what
  the plugin has now, and the line says "<server> now has Matty Plugin 4.6.0 ready. Tap Install
  again in a minute." (with no version said, or one that cannot be read, "Couldn't get the update.
  Try again in a moment."). When the plugin refuses the bundle, `/access` is read again too, so an
  Install that cannot work stops being offered.
- "Installing…": that file, exactly as it came, goes to Mattermost's own plugin upload
  (`POST /api/v4/plugins`, multipart, `plugin` under the name `ceo.villa.matty-4.5.0.tar.gz`,
  which the app builds from the version, and `force` = `true`), with the session, as **Plugin
  Management** does on the web. Mattermost installs the plugin before it answers, so its answer is
  waited for up to two minutes. An upload that gave no answer may still have installed it, so it
  goes on to the wait as one that was answered; only a refusal ends the install at once: one in
  Mattermost's own words, or a 4xx with no words, as from a proxy that turned the upload away
  ("Couldn't install the update. Try again in a moment.").
- Then `/access` is read every two seconds, for a minute at most (each read held to what is left
  of the minute), until the plugin's version is the new one or newer, which the line names:
  "Matty Plugin 4.5.0 is installed."

The file is removed at the end whatever happens; one left by an app that was stopped in the
middle is removed when the app next starts, and a sign-out's wipe of the caches removes it too.
The plugin answers `503` `stopping` with its sentence when it stopped while it got the bundle,
shown like any other refusal. A failure says the sentence the plugin or
Mattermost gave (one paragraph, 300 characters at most) under the line, or "The update is larger
than 64 MB.", "Couldn't get the update. Try again in a moment.", or, when a minute passes with
the old version still answering, "Couldn't install the update. Try again in a moment." after an
upload that gave no answer and "<server> took Matty Plugin 4.5.0 but is not running it yet. Look
in System Console > Plugins." after one Mattermost answered; the button comes back. An end is
said until the Plugins screen is opened again. One that `/access` has since contradicted is not
said at all: "is installed." only while the running version is not older than the one installed,
and a failure only while the running version is still older than the one that failed. Both requests go to the signed-in server, and nothing goes anywhere else. None of this
is there for a person who is not a system admin, for a plugin older than 4.4.0, or when `install`
is false or missing.

The Admin page (Server admin on the You page, for system admins) carries the plugin's card through
the module's `AdminCard` hook, for a plugin from 4.4.0. It reads `GET /api/v1/admin/update`, the
System Console card's own route, and says what it says: "This server runs Matty Plugin 4.9.0.",
what the last look found and when ("Matty Plugin 4.10.0 is out. Last looked: 5 min ago.", whose
release page opens on a tap only when it is the page the app builds), why a newer version cannot
be installed from here (in the System Console card's words), how many phones are in voice when it
can, and the last trouble. While **Look for updates** is off it says "Looking for updates is off.
Turn on Look for updates in its settings." with a button to them (on a plugin older than 4.10.0, whose
settings can't be changed from Matty, it names the System Console), and offers no
**Check now**. While it is on, **Check now** sends `POST /api/v1/admin/update/check` and shows the card it
answers with; a look less than a minute ago is refused with the server's own sentence, and a 409
(updates turned off meanwhile) shows the off sentence above. Under it is the Plugins screen's own
line, the same **Install** (named "Install 4.10.0") with the same question and steps. Opening the
page, and every Check now that answers, reads `/access` again as opening the Plugins screen does,
so the offer follows.

Above that card, the same hook draws what needs attention (`AdminAlerts.kt`) and the ways to the
module's own admin pages, which are panels of the plugin's route for system admins only:

- **Plugin settings** (`PluginSettingsUi.kt`, from plugin 4.10.0) is drawn from
  `GET /api/v1/admin/settings/form`: the sections, the kind of each setting, its help and its value.
  Changes are kept in memory and sent together with `PUT` and the revision they were made from. A
  revision that is no longer the current one is a conflict: the edits stay, the new values are shown
  under them. A `confirm` refusal is asked about, a `bad_setting` one stands at its setting. A secret
  is never sent by the server, only that one is set. A `test` (from plugin 4.14.0; ntfy has one) is a
  button: it sends the section's unsaved changes with `POST` to the `route` it names, always one of
  the plugin's own under `/admin/`, saves nothing, and shows the answer's `done` and `failed` until
  something in the section changes. A section's `console` names what is only in the
  System Console, or, where Matty has a page for it, leads there (`adminPlaceOf`)
- **Plugin status** (`AdminStatusUi.kt`) reads the System Console's own cards: `/admin/push`,
  `/admin/voice`, `/admin/appcheck`, `/admin/airtime/status` and `/admin/media/cache`
- **People and moderation** (`ModerationPages.kt`): who may watch, clips and reports, preview
  pictures, sounds, connected accounts, chat levels and announcements. The hook `AdminUserCards` puts
  the same for one person on their page under People. Whom an admin unlinked and kept from setting up
  streaming (`GET /admin/publish-keys`, from plugin 4.15.0) stands under the people let in, with **Allow
  again** (`DELETE /admin/publish-keys?userId=`); an older plugin answers 404, and nothing is shown.
  Everybody's streams (`people` in the same answer, from plugin 4.16.0) stand there too, and each on the
  person's own page. `canTake` and `canReset` alone decide on the two buttons: taking a token that was set
  up by hand over (`POST /admin/publish-keys/take-over`, `{"userId"}` or `{"all": true}`) and another
  token (`POST /admin/publish-keys/reset`). Both ask first, and no answer has a token in it. `ends` is
  another stream of theirs that taking this one over ends, which the question names, and `told` in the
  answer of the second is whether the plugin tells the person
- **History cleanup** (`HistoryCleanupUi.kt`, from plugin 4.8.0): the rules, a count of what would go,
  and confirming, pausing and resuming it. Only the plugin's nightly run deletes

The hook `adminNews` says whether something waits for a system admin there, for the dot beside
Server admin.

### Checking each other

Three checks, shown together in Settings → Verification: the app's own under a seal, the other two
a row each with a green, red or grey mark. The panel's menu has the same in small
(`MiniVerification`): the seal, a mark for each check, and words only for a check that hasn't
passed; a tap opens the whole card in a sheet. Green is only for what was checked and holds
(`PluginCheck.passed`), as the server stands now: a pass given to an earlier version of the app, or
a release the server no longer reports, does not count. What is not known yet is grey, or red where
the server refuses a Matty it has not checked.
None of them stops anything working, unless the server's admins choose to refuse a Matty that fails
the third. The certificates they rest on are Matty's own two, RSA 4096 and ML-DSA-87, whose digests
are in [Installing Matty](INSTALL.md#verify) (`verify/MattyCertificates.kt`; a test
holds them to those digests).

**The app, of itself** (`verify/SelfCheck.kt`). Once at start, the app reads Android's record of
how it is signed: the official build is signed now with the ML-DSA certificate, with the RSA one
before it in its history, and nothing else. The seal in Settings → Verification says "Official
build", "Not the official build", "Development build" (a debug build) or "Couldn't be checked"
(Android gave no record), and under it what that rests on. "Certificate fingerprints" there opens the
certificates Android names for this copy, never the app's own constants, so an altered copy shows the
altered one's; "Check it yourself" opens the page that publishes the real ones. It is the app's own
word about itself, so it catches a copy that was repackaged carelessly and nothing more, and the page
says so beside the fingerprints. It is the one place the post-quantum signer is looked at from the
app's side.

**The plugin's release** (`VillaNetRelease.kt`, `verify/ReleaseSignatures.kt`). A release of Matty
Plugin is signed with the same two keys: its bundle carries a manifest of its files (each one's
SHA-256 and size) and an RSA and an ML-DSA-87 signature over the manifest. When `GET /api/v1/access`
shows a version the app has not checked on this server, it fetches `GET /api/v1/release` and
verifies both signatures with the phone's own providers against the two certificates it holds
itself (never one that travels), then reads the manifest strictly: product `ceo.villa.matty`, kind
`plugin`, and the version the server reports. The line is "Matty Plugin 4.0.0 · signed release
(RSA + ML-DSA)", "Matty Plugin 4.0.0 · not a signed release" (a development build, or somebody's
own), or "Matty Plugin 4.0.0 · release not verified: " and why. It is never signed on one
signature alone, and a phone that cannot check ML-DSA-87 says so. What this shows is which release
the server presents, not what code it runs: a server program that was altered can present a
genuine release's manifest. An older genuine release still reads signed. Unsigned and unverified
plugins work all the same.

**The app, to the server** (`VillaNetAppCheck.kt`, `verify/KeyAttestation.kt`). The server's
setting Check the Matty app (System Console › Plugins › Matty › App check) is *Check, and show the
result* by default; *Off*, or *Check, and refuse a
Matty that fails*. While it is on, the app proves itself once per session and app version, in the
background: it asks for a challenge (`POST /api/v1/app/challenge`), has the phone's secure hardware
(StrongBox where the phone has it, else its trusted environment) make a new key for a challenge
derived from that one, the address the app reaches the server at and the person's user id, reads
the key's certificate chain, deletes the key, and sends the chain (`POST /api/v1/app/attest`). The
chain is a statement signed in the phone's secure hardware, back to Google's attestation roots,
naming the app that asked (its package and the certificate it is signed with) and how the phone
booted. The server holds it to those roots, to a copy of Google's revocation list shipped with its
release, and to Matty's RSA certificate (or one its admins add); the phone must have a locked
bootloader and a verified system, or GrapheneOS, or a boot key its admins list. The line is "This
phone's Matty is verified by this server", "Not verified by this server." and why not, "This
phone's Matty is being checked by this server", "Not checked by this server yet." and why this
phone could not make the proof, the server's own reason when it holds nothing (its rules for the
check have changed, or it could not read its records), or "This phone's Matty has not been checked by this server yet"; with the check off there is none. A
server that refuses answers Matty `403` (`app_unverified`) everywhere but the lock screen, these
checks and taking its push registration back (`DELETE /api/v1/me/push`, from 4.1.0), and the panel says "Matty is for the official Matty app" (the server's name in the first
place) with the server's reason and **Try again**, which proves the app once more; so does
Refresh. When the server's admins change the check's setting or what it accepts (or the Site
URL), the server tells every open Matty at once, and a verdict given under the old rules no
longer counts: the app proves itself again at once, or half a minute after its last proof if that
was more recent, and Refresh proves it at once (a server that keeps dropping its verdicts is
proved to five times, half a minute apart, then not again for ten minutes); a refusal on any request is heard at
once, and the panel then shows it on every tab instead of what the server refuses, until a
request is answered again. The web panel is never refused.

A pass with Matty's own certificate also earns the person the achievement `android`, "Official Matty
for Android", from Matty Plugin 4.14.0 (Matty Plasma's proof earns `plasma`). The app does nothing for
it and is told nothing of it: it comes with the boards like any other. Such a family counts in the unit
`app`: opened or not, one step and one coin (`AwardRules.kt`, `VillaNetAwards.kt`). So does `freetimes`,
"Added free times", from Matty Plugin 4.16.0, in the unit `once`: held for as long as somebody's free
times are saved. For a family this app has no coin of, `coin()` draws the 24/7 channels'.

What it cannot do: Android attests an app's first certificate, the RSA one, never the ML-DSA one,
so the post-quantum signature protects installs and updates on the phone but cannot be proved to a
server. A program that hides what it is cannot be told from the web panel, so refusing stops honest
copies that were altered or rebuilt, not a determined impostor. And it holds only while the phone
itself is intact: its secure hardware unbroken and its attestation key not leaked. Nothing is sent
anywhere but to that server, and the server contacts nobody to check it
([PRIVACY.md](PRIVACY.md) says what leaves the phone for it).

### A minimum Matty

From 4.4.0 a server's admins can set the oldest Matty its plugin takes (**Minimum Matty
version**, in System Console › Plugins › Matty › App check). The plugin reads the version from the
User-Agent Matty sends with every request (`Matty/0.1.32 (…)`; a debug build's `-debug` is left
out), says the minimum to everybody as `app.minimum` in `/access`, and refuses an older Matty
`403` (`app_outdated`, "This server needs Matty 0.1.33 or newer. You have 0.1.32.") on every route
of its API but `/access`, `/me`, `/release`, the app check's two, `DELETE /me/push` and
`POST /voice/leave`. A Matty in voice through that server whose version does not meet a minimum
that comes into force is taken out of voice by the plugin (`end` `off`, with that sentence), and a
join that was still connecting then is answered with that refusal.

On `/access` naming a minimum newer than itself, or one it cannot read (it reads a version as the
plugin does: three numbers of up to nine digits, none with a leading zero), or on any refusal
`app_outdated` (a picture's too), Matty closes that server (`data/session/AppNeed.kt`,
`ui/lock/UpdateGate.kt`): nothing of it is drawn, and a page that cannot be dismissed says "Update
Matty" and "<server> needs Matty 0.1.33 or newer. You have 0.1.32." ("<server> needs a newer version
of Matty. You have 0.1.32." when it was not told which), with **Get the update** (the newest release
of the app's repository), **Check again**, and the lock screen's **Switch server** and **Sign out**.
A server that also asks for an unlock shows its lock first and this page after it. What was heard is
kept with the saved server, so the page is there at the next start before the server answers. While
it shows, `/access` is read as it appears, when Matty comes back to the front, and on **Check
again**, at least five seconds apart (while the plugin's module is not attached, **Check again**
reads the server's plugin list instead). The page goes on an answer, asked after the last refusal,
whose minimum this version meets or that names none (a plugin of 4.3.0 or older names none); an
answer that closes is not believed when it was asked before the last answer that opened. It also
goes when the server's plugin list no longer has the plugin, or when Matty itself is updated past
it. The page scrolls when it is taller than the screen. A voice call and a stream of that server end
when the page comes, and nothing the plugin would refuse is asked meanwhile: no streams, accounts,
clips or boards, and no push registration but its removal. What push owes that server stays owed and
is sent as soon as the page goes. Its notifications still arrive, and **Reply** and **Mark as read**
on them still work: they are Mattermost's own, which the plugin does not refuse; a tap on one waits
behind the page. Matty 0.1.31 and older are not closed: they are refused what they ask the plugin
for, and still get the list of who is live, which goes to every open client, but cannot play from it.
And Matty says its own version: a changed copy can say any version, or not say it is Matty at all,
and then neither the minimum nor the App check refuses it; *Check, and refuse a Matty that fails*
turns away only a copy that says it is Matty and is not the official build.

### Push notifications

Settings → Notifications has the switch **Push notifications** ("Through a UnifiedPush app on this
phone, so Matty need not stay connected."), **Change UnifiedPush app** once one is chosen (always
the list of those installed, never the phone's default), and one line for the server on screen,
which while push is on asks that server again each time Settings comes back (`push/PushLine.kt`;
`<app>` is the UnifiedPush app's name on the phone):

- "No UnifiedPush app is installed on this phone", with **What is UnifiedPush?** (unifiedpush.org);
  or, with push off while the chosen app is installed but takes no registration, "`<app>` isn't set
  up for UnifiedPush right now: open it first"
- "Your UnifiedPush app was removed", with **Set up again** when another one is installed, else
  **What is UnifiedPush?**. Only a chosen app that is uninstalled, or that is now signed by somebody
  else, counts as removed
- "`<app>` isn't set up for UnifiedPush right now: open it, then Set up again", with **Set up
  again**: it is installed, signed as when it was chosen, but takes no registration (a UnifiedPush
  app may switch that off while it needs setting up). **Set up again** opens that app when no other
  takes registrations. Matty keeps its registrations meanwhile and deletes nothing at the server;
  once the app takes registrations again, Matty registers them again, with the same tokens, at the
  next start, when Settings looks, or when Matty comes back to the front
- "`<app>` no longer has Matty's registration: Set up again", with **Set up again**: the app was
  taken as removed, and is installed and taking registrations again
- "Notifications are off for Matty"
- "This server doesn't offer push notifications: it needs Matty Plugin 4.1.0", or, while the
  server has push switched off, its own sentence ("Push notifications are switched off on this
  server." when it gives none)
- "`<app>` stopped delivering for Matty", with **Set up again**
- "This server can't be reached right now: Matty asks again when you come back here or the network
  changes"
- "Asking `<app>`…", "`<app>` is temporarily unavailable" (until a push or a new address comes),
  "Open `<app>` and finish setting it up", "`<app>` can't reach its push server: trying again when the
  network is back", "`<app>` did not register Matty"
- The server's own sentence when it will not take the address (a push server not on its list, a
  private address, one too long), or "This server doesn't accept the address your UnifiedPush app
  gave." when it gives none, with **Try again**, which sends it once more (say, once the server's
  admins have listed that push server); otherwise that address is not sent again until the
  UnifiedPush app gives another or push is set up again. When the server's app check refuses this
  Matty, its sentence shows the same way, with no button, and the address goes once the check
  passes
- "Your push server (`<host>`) refused this server's messages", with ". If it is ntfy, it may need
  to allow anonymous publishing to up* topics" when it looks like ntfy, and **Try again**. The
  server itself tries one message at most once an hour, and one that goes through makes it work
  again
- "This server can't reach your push server (`<host>`)", with why when the server says (": the
  server's address rules don't allow it", ": its certificate did not verify"), or, when the push
  server answers but not with a yes, "Your push server (`<host>`) doesn't take this server's
  messages: it answers, but not with a yes"; both with **Try again**. The server itself tries one
  message at most every ten minutes, and one that goes through makes it work again. For this line
  and the one above, Matty registers again by itself once: one `PUT`, the next time it asks the
  server how the registration stands (at a start, when Settings looks, or once a server that could
  not be reached answers again), for a registration the server says is refused or failing. A
  registration whose check message the server already found refused or failing when Matty asked
  about it (45 s after the `PUT`) has had that try. No other goes until the server answers that
  the address is confirmed or to be sent again, or a new address goes (the line and its **Try
  again** stay when the server lets that same address go)
- "Couldn't register with this server yet: trying again", with **Try again**, while the address has
  not reached the server: it goes again by itself while Matty runs (after the server's wait or 30 s,
  then twice more, the wait doubling, ten minutes at most), and at the next start, when the network
  comes back and when Matty comes back to the front
- "`<app>` has not delivered the check message: open it and make sure it is connected", with
  **Try again**: three `PUT`s, 45 s apart, and the server still waits for the `hello`. A `hello`
  that arrives later while the server still waits for it is confirmed as ever. With Matty Plugin
  4.1.1 a push server that answers 507 is sent the check message again for ten minutes, and one
  that took it keeps it for the phone, so opening `<app>` is usually enough; **Try again**, for
  after that, sends the address once more, and the line is
  "Waiting for the first push" again while its check message is waited for as the first was
- "Waiting for the first push", until the server says the address is confirmed. With Matty Plugin
  4.1.1, a push server that answers 507 because the phone's UnifiedPush app has not connected to
  it yet (as ntfy does when it limits by subscriber) leaves this line, then the one above, and
  push works by itself once that app connects within ten minutes
- "Working through `<app>` (`<push server's host>`)", with ", for 1 of your 2 servers" when there are
  several, and **Send a test**; then "Sent: the test notification should arrive in a moment."
  until the test arrives (as the notification "Push notifications are working") or for ten seconds.
  When the ten seconds pass without it, "The test notification has not arrived: open `<app>` and
  make sure it is connected" ("your UnifiedPush app" when it has no name) shows instead, until a
  test arrives, **Send a test** is pressed again, the line is no longer "Working through", or
  Settings is left; Matty then also asks the server once how the registration stands, without
  sending the address again by itself, so that one it has found refused or failing meanwhile shows
  its own line and **Try again**

**Stay connected in the background** says "Instant mentions and DMs on phones without push.
Android shows a silent notification while it runs. Matty does not stay connected while push works
for this server. While Matty stays connected, Mattermost shows you as Away instead of Offline."
Matty runs the background connection only while that switch is on and push does
not work for the server on screen, "works" being exactly the "Working through" line above, and the
person's own Mattermost mobile push setting not being "Never" (`ConnectionService.wanted`). When
Android restarts it after closing Matty, it keeps running until the server has said what that
setting is. Until a server has said it, while push works for that server, opening Matty or turning
to that server leaves the background connection running or stopped as it was
(`ConnectionService.move`); turning the switch off stops it at once. It follows every change of
push and of the switch by itself, and is asked again each time Matty comes to the front, the one
place Android lets it start; the switch itself is never changed. While push works, the switch is on and the connection does not run, a line under it says "Push works for this server, so Matty is not staying connected
in the background and shows no notification for it." While the connection runs, "Turn off
Background connection there: Matty stays connected and the notification goes." with **Hide its
notification**, which opens Android's settings for the "Background connection" channel; once that
channel is off, "Its notification is hidden. Matty stays connected." **Notify for
every DM** then says "Pushes follow your notification preferences on this server; this switch is
for the live connection".

Mattermost shows a person Online or Away while any connection of theirs is open, and Offline only
once the last one closes. So when Matty goes to the background and neither the background
connection, a stream playing on nor a voice call runs, the chat socket makes no new attempt if it
drops and is closed 15 seconds later (`BackgroundSocket.plan`); coming to the front opens it again,
picking up the events missed meanwhile. While one of those runs, the socket stays as it is. Over a
socket that is up, Matty tells Mattermost the person is active when Matty comes to the front and on a
touch or key at most once a minute (`user_update_active_status`, never a status set by hand), never
from a notification, a push or the background.

Notifications go in the channel "Messages" ("Messages your server notifies you about"). With
more than one server saved, each says under it whose it is: the server's name, or "@username ·
name" when another saved server has the same name ("@username · host", its address's host, when
that server's account has the same username too). A notification Reply was sent from goes once
the reply is posted, unless a message came to that conversation while the reply was being sent:
then it stays, with the reply after its lines. Mark as read takes a notification away once the
server has it, and leaves it when a message came meanwhile. One whose action could not be sent
stays, with Matty's line "Couldn't send" under its messages. Mark as read on a thread's
notification reads the thread up to the newest message it showed. The notice "Signed out of
`<server>`" (with "(@username)" after it when another saved server has the same name) goes when
you sign in to that server again, and a second sign-out from it replaces the first notice.
