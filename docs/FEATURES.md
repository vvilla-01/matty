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
| GIF picker | ✗ (desktop/web only) | ✓ Same Giphy setup as desktop: the server's key, posted as `![gif](url)`; searched by the server where its Matty Plugin does that |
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
- Inline images and animated GIFs (one with words on its line shows between them; only a badge or an
  icon stays a link in its sentence), file attachments, video playback, link-preview cards. Videos
  show a frame of themselves in the chat (Mattermost makes previews for pictures only, so the app
  takes one, reading just the part of the file it needs), and pictures fade in over the server's
  own blurred miniature. Pictures and videos show whole, at their own shape, two to a row when a
  message has several. A tile drawn before its file's shape is known takes that shape once, as
  soon as it is. Two tiles in a row change together, once nothing more will be learned about
  either: each has a stored size, or is a picture that has been shown, or a video whose shape has
  been read or that no frame can be had from (that one stays 16:9). A picture that Mattermost
  makes no preview of (a HEIC or an AVIF) is drawn from the file itself, up to 24 MB; so is a WebP
  that moves, and it plays or holds still as the GIFs do.
- YouTube and Spotify links show as cards made from the server's link preview: a video with its
  picture, a play mark and its title; a song, album, playlist, artist or podcast with its artwork,
  who made it and what it is. A tap opens it in the YouTube, YouTube Music or Spotify app when it is
  installed (YouTube in OpenTubeX or FreeTube, see below), otherwise in the browser; a long press opens
  the message's menu. The card stands in for the link's address when the address is the whole message,
  a line of its own, or the first or last thing in it; the rest of the message stays as written
- Links to videos open in [OpenTubeX](https://opentubex.org) or in
  [FreeTube](https://github.com/MarmadileManteater/FreeTubeAndroid) when they are installed: YouTube's
  videos, playlists and channels in either of them, and in OpenTubeX also videos and music on Twitch,
  Rumble, Kick, Odysee, PeerTube, Dailymotion, SoundCloud, Bandcamp, Bilibili, niconico, Vimeo,
  media.ccc.de, TikTok, Instagram, Facebook and VK, and channels on Twitch, Rumble, Kick, Odysee,
  Dailymotion, SoundCloud and Bilibili. Settings › Chat has the choice for YouTube (**Automatic** takes
  OpenTubeX before FreeTube) and a switch for the other sites. For one link, hold it down, or the
  message whose card it is, to open it in another of these apps, or in the site's own app or the
  browser. Some links open as before and only offer OpenTubeX there: posts on X, Reddit, Bluesky and
  Instagram, which can be without a video, albums on Bandcamp and sets on SoundCloud, of which OpenTubeX
  plays the first song, and the short links of SoundCloud and Bilibili. OpenTubeX Lite plays YouTube only
- The newest stretch of each conversation is kept on the device, encrypted, so a conversation opens
  at once and only what changed since is asked of the server; pictures, GIFs and video frames are
  kept the same way. Deleted messages leave the device too. With them the app keeps the people it
  has loaded (their names, position and which picture they have, whether they are a bot and when
  their account was made, changed or deactivated; never their email address, roles, language, time
  zone or custom status) and, with Matty Plugin, its boards and banners, so names and profiles show
  at once and are then checked with the server. Switch it off in Settings → Chat ("Keep recent
  messages on this device"), which also wipes what was kept
- Matty opens in the conversation that was open last, beside the list it was open with: its team's, whose
  channels are asked for with the very first requests, or the direct messages
- **Load ahead** (Settings › Chat, on by default): while Matty is open, the newest messages of up to
  12 conversations, unread ones first, are fetched before you open them and kept as above (only
  while recent messages are kept), without marking anything read; on a network that isn't metered
  and outside Battery Saver, the pictures in them too, and the shape of the videos in them (read from
  each video's header, never a frame of it), at most 60 each time (Matty Plugin's clip thumbnails
  among them); once Matty is in the background, nothing more is asked ahead and no more
  pictures are fetched. In an open conversation the next older page is fetched before you scroll up
  to it
- Slack-style message attachments with working buttons and select menus. A picture inside a link is a
  button too, as wide as the message says (`=300x83`), with its words in its place until it loads; two short
  fields stand side by side, except with very large letters
- Discord-style message grouping, day dividers, a "NEW" divider, mention highlighting
- Threads (collapsed reply threads) with participant faces, follow/unfollow, and inline reply
  quotes when threads are off: above a reply stands the first message of its thread, or, if the
  reply quotes somebody (from Matty or from Mattermost's own Quote button), the words it quotes and
  whose they are, in up to three lines. A quote at the start of a reply is not repeated in it, one
  after other words is. A tap opens the thread at the quoted message. If two people wrote the same
  words, nobody is named. If the message was changed or deleted since, or can't be loaded, the whole
  quote stays in the reply, under "Replying in a thread". A thread follows its newest reply as a chat does: after you send
  one it goes to it, and somebody else's is followed while you are at the newest end, not while
  you have scrolled away. Scrolled away, a pill above the reply box counts the replies by others
  that arrived below what you have seen ("2 new replies"), counts down as they come into view, and
  glides to the newest reply when tapped. What comes into a thread while it is open in front of you
  counts as read, as in a channel; one you marked unread stays so until you open it again or write in it.
  After a lost connection that waits until the replies missed meanwhile are there
- Search, Mentions, Threads, Saved, Pinned, a thread, Channels, New Message and the slash commands
  under Plugins: when loading fails, the page says why, with Try again, and never looks empty.
- Search, Pinned, Mentions and Saved: tapping a message opens it where it is. In its channel, the
  channel pages back to it (up to 1,000 messages) and it sits in the middle of the screen, lit for
  a moment, kept there while the pictures around it take their shape. A reply under collapsed
  threads, a message further back, or one in a channel you are not in opens in its thread, lit
  there. A long thread pages on to the reply (up to 1,000 posts past its first 200); a reply further
  down than that, or a message that does not load, says so. A link to a message opens the same way.
  A link to a channel opens it in the team that the link names, and says so when you aren't in that team
  or that channel. Nothing opens over a conversation or a page you went on to while it was being fetched.
  Holding a result down gives the message's menu; a double tap there adds no reaction
- Typing indicators (gone as soon as the message is there), edit, delete, pin, save, mark unread, quote, copy link. An edit the server
  refuses (a message older than its edit window, say) stays in the box with the reason shown, and
  Edit is greyed, with why, once a message is past that window. Where your roles on the server allow
  it, you can delete other people's messages too: the question names whose message it is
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
  MP4 (one the phone can't read goes as it is). Original keeps videos at their full quality, and so
  do Files, as long as the server takes files that large; an MP4 or MOV loses its subtitles and
  chapters with its hidden details ([PRIVACY.md](PRIVACY.md)). The upload's tile shows a compress
  sign over the percent done (TalkBack says "Compressing… N%") and then the upload, with the size
  of what is sent; removing it stops the work. While a video is made smaller and sent, Android
  shows "Preparing a video", and the work carries on with Matty in the background and with the
  screen off
- Your own pictures and videos are measured before they're sent, so their tiles have their shape
  the moment the message appears
- **Photo quality** (Settings › Chat): large photos from Photos & videos and from shares are made
  smaller before they're sent (2560 pixels on the long side), or kept at full size with Original.
  They go as WebP where your server has the Matty Plugin 4.12.0 or newer and keeps its files on its
  own disk, and as JPEG elsewhere: Mattermost's own previews of a WebP photo are washed out, and the
  plugin puts them right. A PNG, such as a screenshot, goes as a WebP with exactly the same pixels
  where that is clearly smaller, unless it has see-through parts, which Mattermost shows only of a
  PNG. A JPEG, PNG, WebP or GIF picked under Files keeps its size and its format; any other picture
  (a HEIC, an AVIF, a raw file) is made a WebP or a JPEG wherever it is picked, or a PNG when it has
  see-through parts. While your server's admins try AVIF for pictures (a setting of the Matty
  Plugin), **Send photos as AVIF (test)** shows here too: a photo that is made smaller and would go
  as WebP is made both ways, the smaller goes, and the row says how the last one compared. Android's
  own encoder makes the AVIF, a little softer than the WebP even at its best. A photo in wide colours
  stays a WebP. Mattermost's website shows an AVIF as a file, without a picture. Sound files (MP3, AAC,
  FLAC, WAV, AIFF, OGG) lose their tags, dates and cover art before they're sent, without a change
  to what plays
- Paste pictures, GIFs and stickers from the keyboard or the clipboard into the message box. The
  text's menu closes once a picture is pasted from it, and words that were selected stay as they
  are. For a screen reader, or whatever else presses for you, the menu comes again with each long
  press. Matty says so when a message would have more than 10 files or a file is over the server's limit
- A message that can't be sent stays in its conversation, also after a restart, and goes by itself
  once the connection is back, in the order you wrote them (for a day; after that you decide). You
  can send it again, edit it or delete it, and the channel list says how many need a hand. One that
  may have reached the server is looked for there before it goes again, so nothing is posted twice;
  when that can't be told, Matty asks you. Drafts belong to the account they were written with
- Matty refuses to send a message, an edit or a notification reply that has one of this phone's own
  sign-ins in it
- **Quick reactions**: pin up to six emoji to a message's menu, for one server or for all of them.
  Places without a pin show what you used last. Double-tap can react with a server's own emoji, for
  that server only, and emoji of people and hands can be used in a skin tone, chosen beside the
  picker's search
- **Compact messages** (Settings › Appearance): messages closer together, without profile pictures
- Mark unread works from any message, your own included, and the NEW line stands there
- Search in one conversation from its info page, direct and group messages included. Search results
  and mentions load further pages as you scroll
- Menus in a bot's message or a plugin's dialog that ask for a person or a channel, with a search
- **Ask before opening links** (Settings › Chat) shows the site a link really goes to before it
  opens. A link whose words show another site's address always asks, also with other words around it,
  and read the way they are drawn: with letters turned round, or other signs for the dots
- **Load pictures from other sites** (Settings › Chat): off, GIFs and pictures that are not on your
  server wait for a tap, and GIF search is turned off
- GIFs, pictures and link previews from other sites come from your server's own copy where it has one
  (Matty Plugin 4.12.0, while its admins have copies of pictures on), and load as before where it has none
- A picture from another site is loaded up to 24 MB and one of your server's own up to 128 MB, within 3
  and 10 minutes. A larger one isn't shown. Nothing is loaded any further once nobody waits for it, such
  as when its message has left the screen, and only a picture that is there whole is kept
- SVG pictures are drawn within limits of time, size and number of shapes. One that goes beyond them shows
  as a picture that couldn't be loaded, and pictures of other kinds never wait for one
- Every picture and GIF in the chat and the GIF picker has a small mark in its corner that says which way it
  came: a faint shield for one your server handed out (a file, its copy, through its image proxy), a yellow
  triangle for one straight from another site, which saw your phone's address. It goes by who really
  answered, is drawn over the picture and never in it, and is left out on a card's tiny icons and full screen
- **Even out volume** (Settings › Chat, on from the start): loud passages in live streams, clips and
  chat videos are turned down, never up, to the level Matty on the computer turns them down to. Voice
  and Twitch keep their own volume. A video in chat can go on in a small player while you read on, and pauses when you leave Matty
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
- Full-screen photo viewer: pinch or double-tap to zoom (a double tap zooms in on the spot you tapped,
  and out again, with a slight bounce), single tap hides everything but the photo; a post's photos and
  videos open together, to swipe through left and right, dots at the bottom saying where you are among
  them. The one you tap grows out of its place in the message, and the one you were at last shrinks
  back into its own; a video starts once it is there, and shows its thumbnail again when it has
  ended, in the small player too
- **Download** in that viewer saves to Downloads/Matty: attachments, and also GIFs and pictures from
  other sites, as the file they are shown from (a GIF your server keeps as WebP is saved as WebP; SVG
  drawings aren't saved)

**Social**
- Team rail with unread pills and mention badges; Home space for DMs and groups. The tab pill's
  Messages button jumps to it, and Home goes back to your first server's channels
- Categories as on the web and in Matty Plasma, folded or not on all your devices: hold one to
  rename it, sort it, move it or delete it (its conversations stay), or open the Categories page,
  from the button beside the team's name, to make new ones, put them in order by dragging, add
  several conversations at once and arrange them by hand. Hold a channel or conversation to make it
  a favorite, move it, mute it or leave it
- Look after a channel from its info page, as far as your roles allow: its name, purpose, header
  and address, adding and removing people, making somebody a channel admin, making it private or
  public, and archiving it. Matty asks first where something is taken away
- Discover, the compass on the rail: the team's open channels, to join or open, with a search by
  name, address or purpose that finds your own private channels too; a new channel, and other teams
  on your server to join from a list or with an invitation link
- **Unread on every server**: Activity, Unread lists what waits on every server you are signed in to,
  mentions first; opening the list marks nothing read. Activity, Threads can be narrowed to unread
  threads
- Member list grouped Online / Away / Do not disturb / Offline with custom statuses, there the
  moment the panel opens (it is read ahead and kept, and follows people joining and leaving). Above it
  "Add people" and "Manage members" for those who may, there from the start as well
- One badge on a picture says both things: its colour is the person's presence, and a mic in it
  means they're in voice (crossed out when muted; crossed headphones when deafened)
- Profile sheets: everything at the top in one glance (the banner, or a band in their color; their
  custom status in a bubble beside their picture; handle, their local time and how far it is from
  yours, about, and for somebody offline when they were last online), then Message and Mention side
  by side, with Manage for a system admin. With Matty Plugin 4.6.0 and its admins' **Show when people were last
  on**, "Last online" keeps counting for people who appear offline by choice, whose own time
  Mattermost stops moving; on your own, tap the camera to
  change your picture, or **Edit profile**, which opens Your profile. The You page (the picture on the tab pill) has the
  same top as your own profile sheet, banner included, no wider than the sheet; its banner is
  looked at only while the page can be seen and stays in place while a screen opens over the page
  or closes; a GIF holds still once that screen has covered it for a second, and plays again when
  the page is back in view
- **Your profile**, on the You page: yourself as others see you, where a tap changes any part (the
  banner, the picture, your name, the line about you), and your look under it (below, with Matty
  Plugin). Your name, the line about you and the colors of your look each change in a sheet and are
  saved there; what the server refuses, the sheet says why, with what you chose still there
- For system admins, **Server admin** on the You page, and **Manage** on somebody else's profile
  sheet. The Admin page has a Matty Plugin card (from Matty Plugin 4.4.0: what runs, what the last
  look on GitHub found, **Check now** while **Look for updates** is on, and the same **Install** as
  the Plugins hub) and People, a search over every account, deactivated ones too. A person's page,
  read fresh from the server each time, shows their sign-in method, two-factor and role, and
  offers: sign out one device ("Windows 10 · Chrome", "Android · Matty", "Linux · Matty") or
  everywhere (personal access tokens are left to the System Console), send a reset email or set a
  new password (typed, or made on the phone: 43 characters with extended ones such as Æ and ¶ among
  them, at least 300 bits of entropy within the server's rules; then optionally signing them out
  everywhere), turn off two-factor, deactivate or
  reactivate, make or remove system admin, and remove them from a team. Every action asks first
  and goes straight to the server, which checks it; never for your own account or a bot, and
  never a permanent delete
- Custom status with presets and "clear after" (Never keeps it until you clear it), presence picker
  (incl. Invisible)
- Expression picker: emoji with search, recents, categories and custom emoji; GIFs via Giphy,
  asked sparingly: trending once a sheet, a search when you stop typing for a moment or press
  Search, from two letters, 50 GIFs at a time, and recent searches not asked again while the
  sheet is open; when Giphy's limit for the key is reached, the picker says so and asks nothing
  more for a while. With Matty Plugin 4.14.0 or newer the server asks Giphy, previews included, so
  Giphy doesn't see who searches (on unless an admin switched it off), with a key and up to a rating
  that its admin can set for everybody. A key of your own in Settings goes before the server's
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
  another) on the panel's header button and title and in the panel's sentences that name it (the
  Plugins hub, and lines about the software itself, such as its release or that it needs an update,
  say "Matty Plugin" whatever the server calls it): live Broadcast Box streams over WHEP/WebRTC, laid out for the window: a feed of
  streams (a grid when there's room), the stream you're watching pinned with what else is live under
  it (side by side on a wide window), full screen when you turn the phone or tap the picture, a
  mini player on the other tabs and an app-wide player bar (just above the message or tab pill)
  once you leave, pull to refresh, one floating header row with the tabs (Live, Clips, Plans,
  Boards), a swipe left or right across the page to the tab beside it and on through the boards,
  one by one, and back (a row that scrolls sideways itself, such as who is in voice, goes to its
  end first), and a red
  count of who's live on its header button, which the panel opens out of and closes back into; the
  bearer-token unlock, the panel's More menu (who you are to the plugin, and **Link my stream**
  for a reader let in, with the same token form as the unlock; from Matty Plugin 4.8.0, "Member"
  when its admins let every member in, who may then upvote clips and join plans, and, while its
  admins set a WHIP address, **Stream to** with the address to point streaming software at,
  copied with a tap, for everybody who may watch; from Matty Plugin 4.15.0, **Set up streaming**
  beside the token form, for a reader who has no bearer token yet and may have the server make
  them one), who's in
  voice, up-next plans with Join, monthly/all-time boards, clips with playback (a New and a Top
  order; from Matty Plugin 4.7.0, while its admins have **Keep the 3 most upvoted clips** on, the
  three clips the server keeps past their time carry a trophy badge "Top 1" to "Top 3" on their
  tile and their card in chat, the list says "The 3 most upvoted clips are kept." under New and
  Top), a viewer with one play and pause button in the middle (shown while the clip is paused and
  for a moment after a tap; at its end the clip shows its thumbnail and waits, and the button plays
  it from the start again) that a tap beside it or Back closes, a frame of its own video for a clip
  the server has no picture for,
  the clip's length at the bottom right of its card in chat; under the video only the clip's name,
  whose it is, a big thumbs-up pill with its count and three dots, which hold the rest (how long and
  how old the clip is, when it goes, what was on, **Share**, **Delete** and, for a linked
  reader, **Report**, which tells the server's admins about somebody else's clip, and **Download**
  on a server whose admins allow it: the clip is saved to Movies/Matty under the server's name for
  it, a long title shortened, with its size in the row and a ring round the dots for how far it has got), Twitch lives (from Matty Plugin 4.6.0, while its admins have **Play
  Twitch streams inside Matty** on, its Site URL is one Twitch's player accepts, the server's
  address is its Site URL's host and the reader may watch its streams) played in Twitch's own
  player on a screen of their own inside Matty, full screen when you turn the phone sideways,
  its cached files deleted when the screen closes, and otherwise opened in
  OpenTubeX, the Twitch app or the browser, native clip and plan cards in chat (a clip pops out right over the chat), LIVE rings on streamers' avatars, a Mumble mic on the avatars of people in voice chat (in chat, the member list, DMs and profiles, beside their presence dot), what people are playing on Steam under their names in the member list and DMs, Discord-style ("Playing ELDEN RING", in place of the plugin's "Live now" badge while they stream it), with the game on their profile, small Steam, Twitch and
  Hytale icons beside the @username of those who connected them (Twitch from Matty Plugin 4.14.0), where a tap lists the accounts
  and opens one, or copies the Hytale name, the picture of their stream on their profile while they are live, awards and trophies on
  profiles (crowns, monthly medals, Top Snooper, Best Clipper, biggest fans, achievement coins —
  the same record the web shows, with the plugin's own artwork, each a square tile with a number
  on its corner when they have it more than once; a tap on one says what it is for, and when), levels for chatting (from Matty
  Plugin 4.8.0, while its admins have them on: "Lv N" after the name of everybody but bots and
  guests in post headers and the member list, their level beside the name on every profile and your You page, in
  a small ring that fills on the way to the next, where a tap says how much is left, the rank and the messages that counted, and a Chat board on the
  Boards tab), your look (from Matty Plugin 4.8.0, while its admins have profile looks on, under
  **Your look** on Your profile, which shows your row in the member list and a message of yours in
  the dark and the light theme over a round button for each part, filled with what is chosen: a
  name color shown to readers with Colorful names on, a background behind your name in the member
  list, an accent for the top of your profile, its Message button and your level, and, where the
  admins allow pictures, a picture or GIF behind your name. The three colors share one sheet, with
  the preview over them following every choice: twenty swatches for each in the order of the
  rainbow, None, and **Custom color** with a slider for the color and one for its brightness.
  **Reset** takes all of it off. The picture is cut
  six wide by one high on the same crop screen as a banner with your row shown as
  it will look, slightly softened under a scrim so the words read and the picture can still be
  made out; every color is taken, and a background no text could be read on is drawn darker or
  lighter, whichever is nearer, which the editor shows before you save; a GIF there moves only
  while its row is on screen and Matty is in front, and **Hold member list pictures still** in
  Settings, Appearance stops them), profile banners across the top
  of a profile and of your You page, three wide by one high (changed from either one, or from Your profile: you drag
  and pinch to choose the part that shows: a still
  picture is cut to it on the phone, and a GIF keeps playing with that part, kept by the
  plugin), voice channels (from Matty Plugin 4.3.0, through the plugin to the server's Mumble
  server, as Discord shows them: a Voice channels category in each team's channel list with who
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
  connection is down (after 30 minutes without one Matty stops trying, and says so), a sentence
  when the network keeps the voice port out of reach (from Matty
  Plugin 4.8.0, voice over TCP where the server's admins switch it on, and a leave the server
  hears at once),
  a notification with Mute and Leave, the call's output on the speaker, the phone, a headset or
  Bluetooth, Android's call audio with echo cancelling, and a short soft sound when you join or
  leave and when somebody joins or leaves your channel, from the call's own output, which
  Settings › Voice › **Voice sounds** switches off), and the composer guard that stops
  a bearer token being posted by mistake. Streams and clips play as media (speaker/headphones),
  pause for other audio, and go quiet if headphones are unplugged. While a phone call has the
  sound, a stream stays muted and Matty says so; a phone call also puts voice on hold until it is
  over. A stream keeps playing with
  Matty minimised or the screen off, for its sound (the picture nobody can see is not decoded
  meanwhile, and picks up again a moment after Matty is back), with a media notification to mute
  or stop it (and lets go by itself when the stream ends, dies, or has sat muted and unseen for
  five minutes). The app and
  Matty Plugin are written to one contract and released as a pair (Matty 0.1.49 works with
  Matty Plugin 4.17.0, and with every release from 4.0.0, and says so when it meets an older one;
  push notifications need 4.1.0, voice channels 4.3.0, the voice server's own mute, the
  update line, the Admin page's Matty Plugin card and a minimum Matty 4.4.0, last online from the
  plugin and Twitch inside Matty 4.6.0, the three most upvoted clips kept 4.7.0, and levels,
  looks, the WHIP address, members, voice over TCP and the phone's leave word 4.8.0, when everyone is
  free 4.14.0, setting up streaming 4.15.0, taking over streams that were set up by hand 4.16.0,
  and the chat of a stream 4.17.0): who is live, in voice or
  wearing the plugin's badge is decided once, on the server, and the app asks only what changed.
  Links to clips and plans posted under the plugin's earlier id, `ceo.villa.villanet`, open as
  the new ones do
- **Checking each other** ([what each check shows, and what it cannot](PLUGINS.md#checking-each-other)):
  the app checks how it is signed itself, verifies that the server's Matty Plugin is a release
  signed with the same two keys as the app (RSA and ML-DSA), and, when the server asks, proves
  itself to it with the phone's hardware key attestation. Settings → Verification shows all three,
  the first under a seal, with the fingerprints of the certificates this copy is signed with, to
  compare with the published ones. The panel's menu shows it all in small, the seal and a mark for
  each check, and a tap there opens the whole in a sheet. When the server's admins change what its check
  accepts, the app proves itself again by itself, and a server that refuses it is shown on every
  tab of the panel with **Try again**

**With Matty Plugin, from the phone.** What the web panel and Matty Plasma can do, Matty can do too.
What a server doesn't offer, or its admins have switched off, is not shown or says what it needs.
- **Watching**: stream cards, the player and profiles say how long a stream has been live. Hold a
  card, or tap its three dots or the faces on it, to see the whole title and everybody watching.
  Links, hashtags and names in a title work. A streamer who is live on Twitch as well has a way to
  their channel there. When a stream drops, Matty waits up to 45 seconds and plays it again by
  itself. If the plugin's lock closes while you watch, it says why, and the stream goes on once you
  unlock. The Live tab lists the games people are playing on Steam now
- **Chatting with a stream** (Matty Plugin 4.17.0): everybody who watches can read and write in the
  chat under the picture, or beside it on a wide window, with the same messages, emoji, GIFs,
  reactions and editing as in a channel. Tap its line to fold it away and see what else is on. It
  is in nobody's channel list, and it is deleted for good when the stream ends. A 24/7 channel's can
  be deleted once a day instead, if your server's admin wants that (Matty Plugin 4.18.0): then the
  empty chat says at what time, and what you are writing stays where it is. Your own stream's
  chat is on from the start: the switch on that line, or **Let people chat with my stream** in Your
  stream and accounts, turns it off for this stream and later ones. Files, threads and slash
  commands stay with your channels, and a stream from Twitch has no chat here
- **Clips**: with a linked stream, tap the scissors on a stream you are watching to clip the last two
  minutes (or what your server keeps); one that has just ended can still be clipped for a while. The
  editor plays the part you chose round and round while you drag its two handles, or use Start here
  and End here. Close it whenever you like: the draft waits at the top of Clips for up to two hours.
  If your server shares new clips in the main chat by itself, the editor says so before you publish,
  and where the clip went after that.
  **Yours** shows the clips you made and those made of your stream; you can delete both, and share
  any clip to any of your conversations
- **Plans**: plan a stream with a title (the real movie, show or game is found while you type, with
  its cover), a day and a time everybody sees in their own time; change it, cancel it or share it to
  a conversation. Say what's on your stream before or while you are live. Tap a plan or a cover for
  its pictures, facts and description. When somebody in a plan goes live once its time has come, one
  tap watches. Profiles list what somebody has planned
- **When everyone's free** (on top of Plans; needs Matty Plugin 4.14.0): the next two weeks with the
  best time to start on each day, for everybody who added their free times, whatever their time
  zone; a line under the title says who is counted, and one under the days what their colours are.
  Tap a day to see who it suits, for how long, and what the clocks of people elsewhere read then;
  **Plan it** starts a plan at that time. While you choose a time for a plan, a line under it says
  who isn't free, and offers a better time close by when there is one; you can plan it anyway
- **Your free times**: until you are counted, a big **Add your free times** stands over those days.
  Behind it is a week to press, with a morning, an afternoon and an evening for every day: tap the
  ones you are usually free in, or the name of a day or of a part for all of it, and **Save**. It
  repeats every week. For more than that there is **Set exact times** (from when until when, on which
  days, into the night too), **Add a holiday**, which is **Away** or **Free all day**, in another
  time zone if you are elsewhere, and your time zone, which is your phone's until you change it.
  Others only learn that you added them, when you are free, on which days you are away on holiday and
  what your clock reads, never what you entered. **Remove my free times** takes them all away, once
  you have said so
- **Boards and awards**: boards for Streamers, Snoopers, Clippers, Chat and Achievements, with your
  own row lit up, the medals of the months that are over and each streamer's biggest fan. The awards
  somebody shows stand beside their name in chat, the member list, stream cards, boards and clips.
  Choose which of yours show, or leave it on Automatic, and see how far your next achievement is.
  There is one for opening the official Matty for Android and one for Matty Plasma (Matty Plugin
  4.14.0), which the server gives by itself once the app has proved what it is, and one for adding
  your free times (4.16.0), which is yours for as long as they are saved
- **Connected accounts** (on the You tab, under Your profile; needs Matty Plugin 4.11.0): connect
  Twitch, Steam and Hytale on the service's own page inside Matty, which never sees your password,
  and disconnect them at any time. The row is there for everybody who can open the panel, when your
  server has any of the three. The same accounts are in **Your stream and accounts**
- **Your stream and accounts** (the panel's More menu; needs Matty Plugin 4.11.0): your stream's
  title, whether clips of it may be made and downloaded, wiping what is kept for clipping, showing
  your stream in the list again, linking another stream or unlinking it, and your connected accounts
- **Set up streaming** (Matty Plugin 4.15.0, on servers whose admins have it on; not for guests): one
  press, on the lock screen or under **Link my stream**, and the server makes you a stream and a
  bearer token, links it to you and opens Your stream and accounts at it. Leave the page meanwhile and
  Matty tells you when it is done, and opens there the next time you go to Matty Plugin. The address
  to stream to and the token are there for OBS or anything else that streams with WHIP: **Show** lets
  you read the token for 15 seconds, **Copy** copies it without showing it, and **Make a new one**
  asks first and then replaces it. When there is a new one you haven't seen, as after a new password,
  the Live tab says so until you have shown or copied it
- **Soundboard**: from the voice screen, or the Live tab while you're in voice. Tap a sound to play it
  to your voice channel. Add your own from an audio or video file, a recording or a clip: choose up to
  6 seconds, listen first, give it a name and an emoji. Matty makes the sound on your phone and evens
  out how loud it is. Rename or delete yours at any time. The sound you tapped fills up as it plays and
  empties again while you wait to play the next one
- **For system admins** (Server admin on the You page): what needs attention on the server stands at
  the top, with a quiet dot beside Server admin when something does. Each leads to where it is put
  right: a reported clip to Clips and reports, trouble with the list of people let in to Who may
  watch, the rest to its settings or status.
  - **Plugin settings** (Matty Plugin 4.10.0) has every setting, with search. Changes are marked,
    kept while you move about and sent with one Save; when somebody else changed the settings
    meanwhile, yours stay and Matty shows what changed. A saved password or key is never shown.
    Under ntfy, **Test these settings** (Matty Plugin 4.14.0) sends a test with what is entered, before
    you save it, and says what ntfy answered
  - **Plugin status** shows how push notifications, talking from Matty, the app check, recorded
    airtime and remembered titles stand
  - **People and moderation**: who may watch, clips and reports, preview pictures, sounds, connected
    accounts, chat levels and announcements (written, scheduled, previewed and posted from the
    phone). The same for one person stands on their page under People. Somebody whose stream you
    unlink can't set up streaming again (Matty Plugin 4.15.0) until you tap **Allow again** beside
    their name in Who may watch, which lists them
  - **Streams and bearer tokens**, in Who may watch (Matty Plugin 4.16.0), lists everybody who has
    linked a stream or had one made. **Take over** has the server look after a token that was set up by
    hand, for one person or for all of them: the stream keeps its name, its hours and that token, and its
    owner can look at it from then on. Where that ends another stream of theirs, it says so first, and
    all of them leaves that person out. **Reset their bearer token** gives somebody a new one. No token is
    shown to an admin
  - **History cleanup** (Matty Plugin 4.8.0) shows what is deleted each night and what stays, counts
    what would go, and lets an admin confirm, pause and resume it
  - Only in the System Console: backups and the settings file, artwork and the bot's picture, the
    birthday list, the theme for everyone, 24/7 pictures, and taking everybody's XP away

**Everything else**
- Sign in with password (+MFA), personal access token, or GitLab single sign-on
- Multiple servers, switchable from the You tab, which shows what waits on each of them. Give one a
  name of your own, or sign out of any of them without switching to it first. Matty asks before a
  switch ends a voice channel or a stream you are watching, and before signing out, where it also
  says how many unsent messages would be lost
- When the live connection has been gone for five seconds with Matty open, a quiet line says
  "Reconnecting…" with **Try again**, or "No connection" while the phone is offline. Once it is back,
  Matty catches up on what changed meanwhile: messages missed in the open chat and thread first,
  asked for until they come, and with them your saved messages and preferences, who is online,
  people's names, pictures and custom statuses, and the server's own emoji. A picture of a message that
  didn't come meanwhile is asked for again
- A server on your home network, by its address there: Android 17 keeps apps from the local network
  until you allow it, so Matty asks when you sign in to such a server, and says so with **Allow**
  where it, a stream or a voice channel can't be reached for want of it. A server on the internet
  needs none of this
- Matty stays on the page you are on when you change the text size, bold text or the phone's language
- While Matty starts, its logo spins from the tap on its icon until your chats are there, in a glow of
  your accent colour, as when Matty Plasma's Bigscreen starts. With animations switched off in
  Android's settings it stands still
- When Matty opens while its server can't be reached, it shows "Couldn't connect" with **Try again** and **Sign out**, keeps trying by itself, and opens the chat as soon as the server answers.
- A server whose Matty Plugin (4.4.0 or newer) has a **Minimum Matty version** newer than this
  one is closed behind an "Update Matty" page that cannot be dismissed: "<server> needs Matty
  0.1.33 or newer. You have 0.1.32.", with **Get the update** (the newest release of this
  repository), **Check again**, and the lock screen's ways to another server and to sign out. It is
  remembered with the server, so it is there at the next start, and goes as soon as the server
  takes this version (or Matty is updated). A voice call or a stream of that server ends. Its
  notifications still arrive, and Reply and Mark as read on them still work. A server that also
  asks for an unlock shows its lock first
- The server's **System-wide notification** (Mattermost's own, which an admin writes in the System
  Console; Mattermost Enterprise Edition has it, also as the free Mattermost Entry, and Team Edition
  does not) shows as a bar at the top of every page, in the admin's colours, and the page moves down
  for it. It has room for two lines, or one on a phone held sideways. Tap it for the whole text,
  where links work as they do in a message. Where the admin allows it, the cross on the bar or
  **Dismiss** below the text puts it away on this phone, also after a restart, until the text
  changes, Matty sees that the admin switched it off, or you sign out. If it was switched off and on
  again while Matty was closed, the same text stays away; a changed text shows for everybody. A
  change by the admin shows at once. With several servers you see the one of the server on screen.
  Pictures and streams in full screen are shown without it, and it steps aside while you type where
  the keyboard leaves little room, as on a phone held sideways. A colour Matty cannot read becomes
  Mattermost's own, and words too close to the bar's colour are black or white. It is not one of the
  Matty Plugin's announcements, which are posts
- Notifications with inline reply and mark-as-read, fed by UnifiedPush (end-to-end encrypted, with no connection kept open; needs Matty Plugin 4.1.0 on the server; Settings → Notifications says how it stands for the server on screen) or, while push does not work for the server, by the live WebSocket; replying from one doesn't make you show as online, and a thread's notification opens that thread, and its Mark as read marks the thread read up to the newest message it showed; with more than one server signed in, each notification says which server it is from. **Show who and what in notifications** (Settings → Notifications), switched off, leaves only that there is a new message, on the lock screen too
- Over the live connection Matty notifies you of mentions, of direct and group messages, and of replies in the threads you follow. **Notify for every DM** (Settings → Notifications), switched off, leaves of the direct and group messages those that name you. A muted conversation, Do Not Disturb and Out of Office hold all of it back, and nothing comes for the conversation or the thread in front of you. Read a conversation or a thread on another device, and its notification here goes too, unless it shows something newer
- **Stay connected in the background** (Settings → Notifications) keeps the live WebSocket open while Matty is in the background, only while push does not work for the server, and Android shows a silent notification while it runs. Matty does not stay connected while push works for this server: it stops by itself when push starts working and starts again, the next time Matty is in front, when push stops working; the switch stays as you left it. While push works, notifications in the background follow your Mattermost push preferences. While it runs, **Hide its notification** opens Android's settings for its "Background connection" channel: turning that off hides the notification and Matty stays connected. While Matty stays connected, Mattermost shows you as Away instead of Offline
- Presence follows Matty: in the background, with no background connection, stream or voice call running, the live WebSocket closes after 15 seconds, so Mattermost shows you Offline; while Matty is open, touching it keeps you Online, and coming back to it shows you Online at once. Other people's presence is asked for as you come back to Matty, and once a minute while it is in front
- Share text, images and files into Matty from other apps: the channel list opens, whatever
  screen was open, with "Pick a conversation to share into" and Cancel, which takes you back to
  where you were; tapping a channel or a direct message takes the share there
- On a phone, a swipe to the left on the channel list or the server rail, or to the right on the member list, brings the chat back. Once it has been open the channel list stays ready behind the chat, so it follows your finger from the start of the next swipe; it begins at its top each time.
- Tablet / foldable layout with all three panes side by side
- OLED, Dim, Light and System themes; Material You, Matty blue or Red accent

## Roadmap

- Offline cache (Room) and faster cold start
- Voice messages; Calls
- More native plugin modules (Matterpoll results, Playbooks checklists, …)
- Channel bookmarks, scheduled posts
