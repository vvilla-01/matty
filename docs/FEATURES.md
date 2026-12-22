[← Back to Matty](../README.md)

# About Matty

**A social-first, native Android client for self-hosted Mattermost.**

Matty is built from scratch in Kotlin and Jetpack Compose — no WebView wrapper, no React
Native. It takes Discord's layout, MarkOut's look (OLED black, floating pills, expressive
motion), and fills the gaps the official Mattermost Android app leaves for people who run
their own server for friends, families and communities. Its launcher icon, a round chat bubble,
is drawn the way GrapheneOS draws its own apps' icons (one black symbol on white, themed-icon
ready).

<p>
  <img src="screenshots/chat.png" width="19%" alt="Chat" />
  <img src="screenshots/channels.png" width="19%" alt="Team rail and channels" />
  <img src="screenshots/members.png" width="19%" alt="Member list" />
</p>

> Matty is not affiliated with Mattermost, Inc. It talks to any Mattermost server (v9+,
> tested on v12) over the standard REST and WebSocket APIs.

## Why Matty

| | Official Android app | Matty |
|---|---|---|
| GIF picker | ✗ (desktop/web only) | ✓ Same Giphy setup as desktop: the server's key, posted as `![gif](url)` |
| Layout | List of channels | Discord-style: team rail, swipe panels, member list, tabs |
| Web plugins | Features disappear | Native modules (Matty Plugin first), plus commands, buttons, menus, dialogs for every plugin |
| Custom post types | "Unsupported" | Rendered natively when a module exists; a readable fallback when not |
| Notifications without Google | ✗ (needs FCM push proxy) | ✓ UnifiedPush (with Matty Plugin 4.1.0), or an optional background connection while push does not work — works on GrapheneOS / de-Googled phones |
| Presence | Basic | Member list grouped by status, presence dots on chat avatars too, custom statuses everywhere, LIVE rings |
| Reactions | Long-press only | Quick-reaction bar, double-tap to react, "who reacted" sheet |

## Features

**Chat**
- Mattermost-flavoured Markdown rendered natively: emphasis, code (syntax-highlighted in
  reds on near-black, with a copy button), quotes, lists and task lists, tables, headings, autolinks, `@mentions`, `~channels`,
  `:emoji:` (including the server's custom emoji), `#hashtags`, and jumbo emoji-only messages
- Inline images and animated GIFs, file attachments, video playback, link-preview cards. Videos
  show a frame of themselves in the chat (Mattermost makes previews for pictures only, so the app
  takes one, reading just the part of the file it needs), and pictures fade in over the server's
  own blurred miniature. Pictures and videos show whole, at their own shape, two to a row when a
  message has several. A tile drawn before its file's shape is known takes that shape once, as
  soon as it is. Two tiles in a row change together, once nothing more will be learned about
  either: each has a stored size, or is a picture that has been shown, or a video whose shape has
  been read or that no frame can be had from (that one stays 16:9).
- YouTube and Spotify links show as cards made from the server's link preview: a video with its
  picture, a play mark and its title; a song, album, playlist, artist or podcast with its artwork,
  who made it and what it is. A tap opens it in the YouTube, YouTube Music or Spotify app when it is
  installed, otherwise in the browser; a long press opens the message's menu. The card stands in
  for the link's address when the address is the whole message, a line of its own, or the first or
  last thing in it; the rest of the message stays as written
- The newest stretch of each conversation is kept on the device, encrypted, so a conversation opens
  at once and only what changed since is asked of the server; pictures, GIFs and video frames are
  kept the same way. Deleted messages leave the device too. With them the app keeps the people it
  has loaded (their names, position and which picture they have, whether they are a bot and when
  their account was made, changed or deactivated; never their email address, roles, language, time
  zone or custom status) and, with Matty Plugin, its boards and banners, so names and profiles show
  at once and are then checked with the server. Switch it off in Settings → Chat ("Keep recent
  messages on this device"), which also wipes what was kept
- **Load ahead** (Settings › Chat, on by default): while Matty is open, the newest messages of up to
  12 conversations, unread ones first, are fetched before you open them and kept as above (only
  while recent messages are kept), without marking anything read; on a network that isn't metered
  and outside Battery Saver, the pictures in them too, and the shape of the videos in them (read from
  each video's header, never a frame of it), at most 60 each time (Matty Plugin's clip thumbnails
  among them); once Matty is in the background, nothing more is asked ahead and no more
  pictures are fetched. In an open conversation the next older page is fetched before you scroll up
  to it
- Slack-style message attachments with working buttons and select menus
- Discord-style message grouping, day dividers, a "NEW" divider, mention highlighting
- Threads (collapsed reply threads) with participant faces, follow/unfollow, and inline reply
  quotes when threads are off. A thread follows its newest reply as a chat does: after you send
  one it goes to it, and somebody else's is followed while you are at the newest end, not while
  you have scrolled away. Scrolled away, a pill above the reply box counts the replies by others
  that arrived below what you have seen ("2 new replies"), counts down as they come into view, and
  glides to the newest reply when tapped
- Search, Mentions, Threads, Saved, Pinned, a thread, Channels, New Message and the slash commands
  under Plugins: when loading fails, the page says why, with Try again, and never looks empty.
- Search, Pinned, Mentions and Saved: tapping a message opens it where it is. In its channel, the
  channel pages back to it (up to 1,000 messages) and it sits in the middle of the screen, lit for
  a moment, kept there while the pictures around it take their shape. A reply under collapsed
  threads, a message further back, or one in a channel you are not in opens in its thread, lit
  there. A long thread pages on to the reply (up to 1,000 posts past its first 200); a reply further
  down than that, or a message that does not load, says so. A link to a message opens the same way.
  Holding a result down gives the message's menu; a double tap there adds no reaction
- Typing indicators, edit, delete, pin, save, mark unread, quote, copy link. An edit the server
  refuses (a message older than its edit window, say) stays in the box with the reason shown, and
  Edit is greyed, with why, once a message is past that window
- With a physical keyboard (a tablet's, say), Enter sends and Shift+Enter starts a new line; the
  on-screen keyboard keeps its own setting
- Composer autocomplete for `@users`, `~channels`, `:emoji:` and `/commands` (including plugin
  commands' dynamic arguments), drafts per conversation, upload-as-you-pick attachments (with a
  frame from each video, and a clear message if a picked file can't be read)
- **Video quality** (Settings › Chat, Standard by default): videos from Photos & videos and from
  shares are made smaller on the phone before they're sent, the way Signal does it: H.264 and AAC in
  an MP4, the short side at most 720, 2 Mbit/s (1.5 beyond 10 minutes) for Standard and 4 Mbit/s for
  High, never bigger than the video was (except one under Signal's smallest bitrates, 96 kbit/s
  with sound and 64 kbit/s without, or one whose length can't be read), an HDR video turned into
  an ordinary one. A video that is
  already H.264 in an MP4 and about that size goes as it is, and so does an MP4 that comes out no
  smaller. One that would be over your server's file limit is made smaller still to fit (down to a
  short side of 480), or isn't sent and Matty says so, with the limit. WebM and MKV videos go as
  MP4 (one the phone can't read goes as it is). Original sends videos as they are, and so do Files,
  as long as the server takes files that large. The upload's tile shows a compress sign over the
  percent done (TalkBack says "Compressing… N%") and then the upload, with the size of what is sent;
  removing it stops the work. While a video is made smaller and sent, Android shows "Preparing a
  video", and the work carries on with Matty in the background and with the screen off
- Your own pictures and videos are measured before they're sent, so their tiles have their shape
  the moment the message appears
- A channel's purpose keeps its Markdown on the chat's header pill
- The message box is a floating pill, the same as the tab bar: messages scroll on behind it, and
  it rises into view with the chat as the tab pill sinks away (and back). The header pills do the
  same at the top: both slide away when you swipe to the channel list or the member list. Scrolling
  up through older messages slides the message box away too (never while you're typing), and
  scrolling back down, or reaching the newest message, brings it back. Scrolled away from the
  newest message, a pill above the message box counts the messages by others that arrived below
  what you have seen ("3 new messages"), counts down as they come into view, and glides to the
  newest message when tapped; with nothing new it says "Jump to present" once you are well up
- Pills, the tab bar and full-screen views are solid to the touch: a tap that misses a button
  never lands on a message, name or row hidden behind them
- The emoji button floats the server's custom emoji just above the box, whether the box is
  empty or not (the keyboard already has the standard ones); while you type it merges into the
  send button. Its card shows them all under the server's name, with no search (`:` and a few
  letters in the box still find any emoji)
- In the box, an emoji's `:name:` shows as the emoji itself, a server's custom emoji as its
  picture, as soon as its closing colon is there; the message still sends the name, so every
  Mattermost app shows it
- Full-screen photo viewer: pinch or double-tap to zoom, single tap hides everything but the photo;
  a post's photos and videos open together, to swipe through left and right, its bar saying where
  you are among them ("2 of 5") and never the file's name

**Social**
- Team rail with unread pills and mention badges; Home space for DMs and groups. The tab pill's
  Messages button jumps to it, and Home goes back to your first server's channels
- Member list grouped Online / Away / Do not disturb / Offline with custom statuses, there the
  moment the panel opens (it is read ahead and kept, and follows people joining and leaving)
- One badge on a picture says both things: its colour is the person's presence, and a mic in it
  means they're in voice (crossed out when muted; crossed headphones when deafened)
- Profile sheets: everything at the top in one glance (handle, their local time and how far it
  is from yours, about, custom status, and for somebody offline when they were last online),
  then Message / Mention. With Matty Plugin 4.6.0 and its admins' **Show when people were last
  on**, "Last online" keeps counting for people who appear offline by choice, whose own time
  Mattermost stops moving; on your own, tap the camera to
  change your picture, or edit your profile. The You page (the picture on the tab pill) has the
  same top as your own profile sheet, banner included, no wider than the sheet; its banner is
  looked at only while the page can be seen and stays in place while a screen opens over the page
  or closes; a GIF holds still once that screen has covered it for a second, and plays again when
  the page is back in view
- For system admins, **Server admin** on the You page, and **Manage** on somebody else's profile
  sheet. The Admin page has a Matty Plugin card (from Matty Plugin 4.4.0: what runs, what the last
  look on GitHub found, **Check now** while **Look for updates** is on, and the same **Install** as
  the Plugins hub) and People, a search over every account, deactivated ones too. A person's page,
  read fresh from the server each time, shows their sign-in method, two-factor and role, and
  offers: sign out one device or everywhere (personal access tokens are left to the System
  Console), send a reset email or set a new password (typed, or made on the phone to the server's
  rules, then optionally signing them out everywhere), turn off two-factor, deactivate or
  reactivate, make or remove system admin, and remove them from a team. Every action asks first
  and goes straight to the server, which checks it; never for your own account or a bot, and
  never a permanent delete
- Custom status with presets and "clear after", presence picker (incl. Invisible)
- Expression picker: emoji with search, recents, categories and custom emoji; GIFs via Giphy,
  asked sparingly: trending once a sheet, a search when you stop typing for a moment or press
  Search, from two letters, 50 GIFs at a time, and recent searches not asked again while the
  sheet is open; when Giphy's limit for the key is reached, the picker says so and asks nothing
  more for a while
- Colorful names, double-tap reactions, quick-reaction bar

**Plugins** — see [docs/PLUGINS.md](PLUGINS.md)
- Native module API (`MattyPlugin`): custom post renderers, full-screen panels, WebSocket
  events, profile extras, LIVE badges, outgoing-message guards, deep links
- Interactive dialogs (`open_dialog`) rendered natively; slash-command autocomplete (pick a command and it's in the box, slash and all);
  message-attachment actions
- A Plugins hub showing what the server runs and how well Matty covers each one. To a server's
  system admins it also says when a newer Matty Plugin is out ("Matty Plugin 4.5.0 is available",
  from Matty Plugin 4.4.0 while **Look for updates** is on), and a tap opens that release's page
  on GitHub. When the server can take it, **Install** beside the line installs it, after asking:
  Matty gets the bundle the plugin downloaded and checked, and uploads it to that same server, as
  Plugin Management does on the web
- **[Matty Plugin](https://github.com/vvilla-01/matty-plugin)**, Matty's companion on the server (id
  `ceo.villa.matty`), shown under the name that server gives it ("Matty" unless its admins chose
  another) on the Plugins screen, the panel's header button and title and the panel's sentences
  that name it (lines about the software itself, such as its release or that it needs an update,
  say "Matty Plugin" whatever the server calls it): live Broadcast Box streams over WHEP/WebRTC, laid out for the window: a feed of
  streams (a grid when there's room), the stream you're watching pinned with what else is live under
  it (side by side on a wide window), full screen when you turn the phone or tap the picture, a
  mini player on the other tabs and an app-wide player bar (just above the message or tab pill)
  once you leave, pull to refresh, one floating header row with the tabs, and a red
  count of who's live on its header button; the
  bearer-token unlock, the panel's More menu (who you are to the plugin, and **Link my stream**
  for a reader let in, with the same token form as the unlock; from Matty Plugin 4.8.0, "Member"
  when its admins let every member in, who may then upvote clips and join plans, and, while its
  admins set a WHIP address, **Stream to** with the address to point streaming software at,
  copied with a tap, for everybody who may watch), who's in
  voice, up-next plans with Join, monthly/all-time boards, clips with playback (a New and a Top
  order; from Matty Plugin 4.7.0, while its admins have **Keep the 3 most upvoted clips** on, the
  three clips the server keeps past their time carry a trophy badge "Top 1" to "Top 3" on their
  tile and their card in chat, the list says "The 3 most upvoted clips are kept." under New and
  Top), a viewer with one play and pause button in the middle (shown while the clip is paused and
  for a moment after a tap; at its end the clip goes back to its start and waits there) that a tap
  beside it or Back closes, a frame of its own video for a clip the server has no picture for,
  the clip's length at the bottom right of its card in chat, a thumbs-up pill
  with its count and, for a linked reader on a server whose admins allow it, **Download** (the
  clip is saved to Movies/Matty under the server's name for it, a long title shortened, with its
  progress on the button), a flag that reports somebody else's clip to the server's admins, Twitch lives (from Matty Plugin 4.6.0, while its admins have **Play
  Twitch streams inside Matty** on, its Site URL is one Twitch's player accepts, the server's
  address is its Site URL's host and the reader may watch its streams) played in Twitch's own
  player on a screen of their own inside Matty, full screen when you turn the phone sideways,
  its cached files deleted when the screen closes, and otherwise opened in
  the Twitch app or the browser, native clip and plan cards in chat (a clip pops out right over the chat), LIVE rings on streamers' avatars, a Mumble mic on the avatars of people in voice chat (in chat, the member list, DMs and profiles, beside their presence dot), what people are playing on Steam under their names in the member list and DMs, Discord-style ("Playing ELDEN RING", in place of the plugin's "Live now" badge while they stream it), with a Playing card on their profile, awards and trophies on
  profiles (crowns, monthly medals, Top Snooper, Best Clipper, biggest fans, achievement coins —
  the same record the web shows, with the plugin's own artwork), levels for chatting (from Matty
  Plugin 4.8.0, while its admins have them on: "Lv N" after the name of everybody but bots and
  guests in post headers and the member list, a rank card on every profile and your You page with
  the bar to the next level, the rank and the messages that counted, and a Chat board on the
  Boards tab), your look (from Matty Plugin 4.8.0, while its admins have profile looks on, from
  **Your look** on your profile: a name color shown to readers with Colorful names on, a
  background behind your name in the member list, an accent for your profile's band and its
  Message button, and, where the admins allow pictures, a picture or GIF behind your name, cut
  six wide by one high on the same crop screen as a banner with your row shown in both themes as
  it will look, blurred under a scrim so the words read; the server makes every color readable or
  says why it can't, and the editor shows which before you save; a GIF there moves only while its
  row is on screen and Matty is in front, and **Hold member list pictures still** in Settings, Appearance stops them), profile banners across the top
  of a profile and of your You page, three wide by one high (changed from either one: you drag
  and pinch to choose the part that shows: a still
  picture is cut to it on the phone, and a GIF keeps playing with that part, kept by the
  plugin), voice channels (from Matty Plugin 4.3.0, through the plugin to the server's Mumble
  server, as Discord shows them: a Voice Channels category in each team's channel list with who
  is in each channel (every channel, or those the server's admins list in **Channels to show**)
  and a green ring while they speak, a sheet to join a channel muted or not,
  a voice screen with everybody as a tile and Mute, Deafen, the output and Leave, and a bar
  while you browse elsewhere; join a channel and talk, muted or deafened, with the call going on with Matty minimised
  (with Matty Plugin 4.4.0, when the voice server holds you muted or deafened though you asked
  otherwise, your buttons and your own row say so after two seconds, your ring stays off while
  you are shown muted, and a tap asks again), your tile and microphone showing you muted, as the
  others hear you, while the voice server's admins mute you, the server's own sentence on the
  voice screen while a join it turned away for a while is waited out, voice joining again by
  itself when the connection goes (at once when the phone loses its network or moves to another,
  as from Wi-Fi to mobile data), with "Reconnecting…" and nobody shown talking while the
  connection is down, a sentence when the network keeps the voice port out of reach (from Matty
  Plugin 4.8.0, voice over TCP where the server's admins switch it on, and a leave the server
  hears at once),
  a notification with Mute and Leave, the call's output on the speaker, the phone, a headset or
  Bluetooth, Android's call audio with echo cancelling, and a short soft sound when you join or
  leave and when somebody joins or leaves your channel, from the call's own output, which
  Settings › Voice › **Voice sounds** switches off), and the composer guard that stops
  a bearer token being posted by mistake. Streams and clips play as media (speaker/headphones),
  pause for other audio, and go quiet if headphones are unplugged. A stream keeps playing with
  Matty minimised or the screen off, for its sound (the picture nobody can see is not decoded
  meanwhile, and picks up again a moment after Matty is back), with a media notification to mute
  or stop it (and lets go by itself when the stream ends, dies, or has sat muted and unseen for
  five minutes). The app and
  Matty Plugin are written to one contract and released as a pair (Matty 0.1.41 works with
  Matty Plugin 4.9.0, and with every release from 4.0.0, and says so when it meets an older one;
  push notifications need 4.1.0, voice channels 4.3.0, the voice server's own mute, the
  update line, the Admin page's Matty Plugin card and a minimum Matty 4.4.0, last online from the
  plugin and Twitch inside Matty 4.6.0, the three most upvoted clips kept 4.7.0, and levels,
  looks, the WHIP address, members, voice over TCP and the phone's leave word 4.8.0): who is live, in voice or
  wearing the plugin's badge is decided once, on the server, and the app asks only what changed.
  Links to clips and plans posted under the plugin's earlier id, `ceo.villa.villanet`, open as
  the new ones do
- **Checking each other** ([what each check shows, and what it cannot](PLUGINS.md#checking-each-other)):
  the app checks how it is signed itself, verifies that the server's Matty Plugin is a release
  signed with the same two keys as the app (RSA and ML-DSA), and, when the server asks, proves
  itself to it with the phone's hardware key attestation. Each says what it found in one line
  in Settings → Verification; the lines about the plugin's release and the app check are also on
  the Plugins screen and in the panel's menu. When the server's admins change what its check
  accepts, the app proves itself again by itself, and a server that refuses it is shown on every
  tab of the panel with **Try again**

**Everything else**
- Sign in with password (+MFA), personal access token, or GitLab single sign-on
- Multiple servers, switchable from the You tab
- When Matty opens while its server can't be reached, it shows "Couldn't connect" with **Try again** and **Sign out**, keeps trying by itself, and opens the chat as soon as the server answers.
- A server whose Matty Plugin (4.4.0 or newer) has a **Minimum Matty version** newer than this
  one is closed behind an "Update Matty" page that cannot be dismissed: "<server> needs Matty
  0.1.33 or newer. You have 0.1.32.", with **Get the update** (the newest release of this
  repository), **Check again**, and the lock screen's ways to another server and to sign out. It is
  remembered with the server, so it is there at the next start, and goes as soon as the server
  takes this version (or Matty is updated). A voice call or a stream of that server ends. Its
  notifications still arrive, and Reply and Mark as read on them still work. A server that also
  asks for an unlock shows its lock first
- Notifications with inline reply and mark-as-read, fed by UnifiedPush (end-to-end encrypted, with no connection kept open; needs Matty Plugin 4.1.0 on the server; Settings → Notifications says how it stands for the server on screen) or, while push does not work for the server, by the live WebSocket; replying from one doesn't make you show as online, and a thread's notification opens that thread, and its Mark as read marks the thread read up to the newest message it showed; with more than one server signed in, each notification says which server it is from
- **Stay connected in the background** (Settings → Notifications) keeps the live WebSocket open while Matty is in the background, only while push does not work for the server, and Android shows a silent notification while it runs. Matty does not stay connected while push works for this server: it stops by itself when push starts working and starts again, the next time Matty is in front, when push stops working; the switch stays as you left it. While push works, notifications in the background follow your Mattermost push preferences. While it runs, **Hide its notification** opens Android's settings for its "Background connection" channel: turning that off hides the notification and Matty stays connected. While Matty stays connected, Mattermost shows you as Away instead of Offline
- Presence follows Matty: in the background, with no background connection, stream or voice call running, the live WebSocket closes after 15 seconds, so Mattermost shows you Offline; while Matty is open, touching it keeps you Online, and coming back to it shows you Online at once
- Share text, images and files into Matty from other apps: the channel list opens, whatever
  screen was open, with "Pick a conversation to share into" and Cancel, which takes you back to
  where you were; tapping a channel or a direct message takes the share there
- On a phone, a swipe to the left on the channel list or the server rail, or to the right on the member list, brings the chat back.
- Tablet / foldable layout with all three panes side by side
- OLED, Dim, Light and System themes; Material You, Matty blue or Red accent

## Roadmap

- Offline cache (Room) and faster cold start
- Voice messages; Calls
- More native plugin modules (Matterpoll results, Playbooks checklists, …)
- Message search filters UI, channel bookmarks, scheduled posts
