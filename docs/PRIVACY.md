[← Back to Matty](../README.md)

# Security & privacy

**Encrypted, end to end of the session.** Release builds talk to Mattermost over HTTPS and
WSS only — sign-in, the session token, messages, files, images, video, and the WebRTC signalling
of live streams and voice channels (through Matty Plugin, on your server). There is no fallback to plain http: an
address typed as `http://` is refused, and a server that only answers on http can't be reached. This is enforced three times over: in the
app's transport policy (`data/net/Transport.kt`), in the HTTP client (TLS 1.2+ only, no
http↔https redirects, credentials refused on any unencrypted hop), and by the Android network
security config. Live streams and voice channels themselves are always DTLS-SRTP encrypted by WebRTC.

**Your session token goes to one place.** It's attached only to requests for the signed-in
server's exact origin (scheme, host and port), so a look-alike host such as
`chat.example.com.evil.net`, another port, or a link in a message can never receive it. API
calls never follow redirects, so a password can't be bounced to another host.

**Certificates.** Only the system's trusted certificate authorities are accepted (a CA installed
by a user, an MDM profile or malware can't intercept Matty), Certificate Transparency is
required, and certificate problems are reported as such — never as "check your connection".
Servers need a publicly trusted certificate (Let's Encrypt works).

**Sign-in.** Passwords and MFA codes live only in memory and are cleared once used; screenshots
and the recent-apps preview are blocked on the sign-in screens; fields are tagged so password
managers can fill and save them. GitLab single sign-on runs in a locked-down web view that only
navigates over HTTPS, refuses certificate errors and mixed content, takes the session cookie
only from your server's own origin, and wipes its cookie store immediately afterwards. Like the
Twitch player's (below), this web view has Google Safe Browsing on: on a phone whose WebView does
that, the addresses it opens may be checked with Google. Your server notes with each session what
it was made on, as it does for a browser: for Matty that is Android and the name Matty, from the end
of the User-Agent of Matty's requests (`Mattermost/Matty`). The web view of the GitLab sign-in adds
the same to its own, so the GitLab you sign in with sees it too. You find it in Mattermost's Active
Sessions, and a system admin in the list of your devices.

**What your server asks of the app.** Matty has no enterprise switches of its own, but it honours
two of Mattermost's own mobile settings (in the System Console; sent by licensed servers,
Mattermost Entry included). *Prevent screen capture*: while that server is on screen, screenshots,
screen recordings, casts and the app-switcher picture show black, dialogs and menus included.
*Biometric authentication*: Matty opens that server only after your fingerprint, face or the
phone's screen lock, at every start and after five minutes away from it (in the background or
with another server on screen), as Mattermost's own app does; nothing of the server shows behind the lock, and a phone with no screen
lock is asked to set one first. From the lock you can also switch to another signed-in server
(which then follows its own rules) or sign out of that one. What a server required is remembered with its session, so it
holds from the first frame of the next start, and only an answer from the server itself can lift
it. Settings shows a line for each one that applies. A server's Matty Plugin (4.4.0 or newer) may
also set the oldest Matty it takes (**Minimum Matty version**), which it reads from the version
Matty names in every request (its User-Agent, `Matty/0.1.32`, as always): this Matty, when it is
older than that, shows that server only as a page saying to update, with the same ways to another
server and to sign out, remembered in the same way, leaves any voice call there, and asks that
server's plugin nothing it would refuse. Matty 0.1.31 and older are only refused what they ask
the plugin for. That server's notifications still arrive, and Reply and Mark as read on
them still work: they are Mattermost's own, which the plugin does not refuse. Two-factor sign-in
codes work as always; a
server that requires two-factor authentication of an account that hasn't set it up gets a
sentence saying to turn it on in Mattermost on the web.

**Your server's system-wide notification.** Its text and colours come with the settings Matty reads
from your server anyway, and nothing is asked of any other site to show it: a picture written in it
is only a link. When you dismiss one, Matty keeps a hash of its text with that server's saved session
on this phone, so that it stays away at the next start. The text itself is not kept, and the server
is not told that you dismissed it. The hash goes when Matty reads from the server that the text has
changed or that the notification is off, and when you sign out.

**Your session, on the device.** Tokens are sealed with an AES-256-GCM key in the Android
Keystore (in the StrongBox security chip where the phone has one); nothing is backed up or
transferred to another device. If the server revokes or expires the session, Matty notices,
wipes it, and asks you to sign in again. It does so only when Mattermost itself says that the
session is over: a sign-in page of something in front of the server signs nobody out. Signing out
ends the session on the server (retrying later if the server can't be reached) and removes cached
pictures and files, web sign-in cookies, and that server's drafts, unsent messages and message
notifications from the phone. What you were writing on the other servers you are signed in to stays.
It also takes that server's push registration away: from your UnifiedPush app at once, and from the
server just before the session is ended there.

**Push notifications (UnifiedPush).** Off until you switch them on (Settings → Notifications), and
only for servers whose Matty Plugin is 4.1.0 or newer with push switched on. When they are on, for
each signed-in server: the UnifiedPush app you chose on the phone (ntfy, say) is asked for an
address, and told the server's name, which it may show; that address, with a public key and a
secret made for that server alone, goes to your server, and to nobody else. The private half of
the key never leaves the phone and is sealed by the same Keystore key as your sign-in. Matty
remembers the UnifiedPush app you chose with its signing certificate: an app of that name signed
by somebody else is treated as removed, as one that is uninstalled is. When Mattermost decides to notify you, your server
encrypts the notification end to end (Web Push, RFC 8291) and sends it to that address; your
UnifiedPush app and its push server pass it on and see when and how big (every push is padded to
one of three sizes), never what it says, nor who it is from. ntfy also keeps each push it received,
still encrypted, on the phone for a month by default.
What a notification shows follows your server's own push-contents setting in Mattermost (full
message, sender and channel only, or nothing but "You've received a new message", in which case
Matty fetches the message from your server itself); the server's unlock and screen-capture rules
don't change notifications, as before. Showing one makes no connection to the server, except to
fetch the sender's picture (and, with that last setting, the message, its sender and its channel).
An app you chose that is still installed but not set up for UnifiedPush right now keeps Matty's
registrations meanwhile, and your server keeps the address until you switch push off or another
address replaces it. Switching push off takes each server's registration away from your UnifiedPush app at once
and from the server with one request; beyond that request, nothing of this is sent anywhere while
push is off. A server that can't be reached right then is told at Matty's next start, or when the
network comes back while Matty runs, and until then may go on sending encrypted pushes to the old
address. While push works for a server, Matty does not keep itself running in the background to
stay connected to it. Whenever nothing keeps Matty connected in the background, it closes its
connection 15 seconds after you leave it, and the server sees you leave. A voice call or a stream
you are playing keeps Matty running and connected as long as it lasts. While Matty is open, it tells
your server you are active when you come back to it and when you touch it, at most once a minute;
never from a notification or the background.

**Notifications on the phone.** Whether or not push is on, so that a message shows only once,
Matty keeps the ids of the posts it showed in the last day (500 at most), never what they said;
with push on, also when each conversation was last read elsewhere (the last 256). With more than
one server saved, a message notification says under it which server it is from (the server's
name, and your username before it when two saved servers have the same name). **Show who and what in
notifications** (Settings → Notifications), switched off, leaves a message notification with nothing
but that there is a new message, so neither the lock screen nor another app that may read
notifications sees more; those of a voice call and a stream still name the channel and the streamer.

**Several servers.** Activity, Unread asks each of your saved servers what is unread, with that
server's own sign-in and only while the list is in front. It keeps the answers in memory and marks
nothing read. A server that asks for an unlock isn't asked before you unlock it: the list then says
only that it is locked, by its name, as the You tab lists it. While a server that blocks screenshots is
in the list, the list can't be captured. A name you give a server stays on the phone. A message you have
begun belongs to the account and the server you began it on, and is never put in front of another.

**A lost phone.** End its session in Mattermost (Profile › Security › View and Log Out of Active
Sessions). Your server reads a phone's session before every push, so from then on it sends that
phone nothing. Mattermost answers a session that has ended and one it could not read just then
alike, so the server reads it again about a minute after the first push it holds back for that
phone (within about a day if nothing is pushed to you meanwhile), and takes it as ended only if it
still cannot be read while other sessions it saw lately can be; a session that has expired is
taken as ended at once. While Mattermost cannot read sessions at all, nobody is taken as signed
out, and nothing is sent to a phone whose session cannot be read. Once the session is taken as
ended, the server sends the phone one last push saying so, which arrives if the phone is online
within the time its push server keeps a push (a day at most; ntfy keeps a push 12 hours by
default, and only for a phone whose ntfy was connected within the last day when its server limits
by subscriber). Matty then
takes that server's notifications off the phone at once and asks the server whether the session
is over, which needs the phone to reach the server. Only when Mattermost itself says so twice, a
second apart, does Matty sign out of that server and say so; what it kept of that server is wiped
at once, or, when Matty was woken only for that push, as Matty next starts. While another server
is in use, only what was that server's own goes at once (its notifications, its name colours, the
messages kept of it, its drafts and unsent messages), and what all servers share (a pending share,
cached pictures and files, web sign-in cookies) is wiped as Matty next starts. When the server still answers for you (it had
only failed to read the session for a while), Matty stays signed in and registers again. With no
answer, Matty asks again when you come back to it or the network comes back, and at its next
start. Until that last push arrives, notifications already on the phone stay.

**Messages kept on the device.** The newest messages of each conversation are kept so it opens
without waiting (Settings → Chat switches this off). With them Matty keeps the people it has loaded
on that server (their names, position and which picture they have, whether they are a bot, and when
their account was made, last changed or deactivated; never their email address, roles, language,
time zone or custom status, nor whether they are online) and, with a Matty Plugin, its boards and
banners, so names and profiles show at once and are then checked with the server. Those never hold
anybody's connected accounts; from Matty Plugin 4.18.0 they do say who has connected a Steam, Twitch
or Hytale account, if you can open the panel. All of it is encrypted with AES-256-GCM under a key that itself is sealed
by the Android Keystore, lives in the app's own cache directory, is capped in size, and is wiped on
sign-out, like the pictures, or when you switch keeping messages off. What a server's session kept
goes as Matty signs out of it, even while another server is in use.

**Messages that wait to be sent.** A message that couldn't be sent is kept on the phone until it goes
or you delete it, so that a restart doesn't lose it: encrypted with a key of its own that is sealed
by the Android Keystore, bound to its server, in a folder Android never backs up. The file goes with
the last such message, at sign-out, and when keeping messages is switched off (they are then kept
only while Matty runs). Drafts are in memory only, per account, and go when Matty closes or you sign
out of that account. So are the messages in the chat of a stream, which go as soon as you stop
watching it. A picture in one is kept like any other picture, until newer ones take its place or you
sign out. Matty compares what you are about to send with this phone's own sign-ins, and refuses a message that has
one in it; neither is written down for that.

**Pasting.** What the clipboard holds is read only when you choose Paste. A pasted picture is copied
into the app's cache until it is sent or removed.

**Load ahead.** While Matty is open (never in the background), and while **Load ahead** is on
(Settings → Chat, on by default), Matty fetches the newest messages of up to 12 of your
conversations, those with unread messages first, and keeps them as above (only while it keeps
messages) without marking anything read, and, with a Matty Plugin, reads its clips, boards and
banners from your server as it would when you open them; on a network that isn't metered and outside
Battery Saver it also fetches the pictures in them, and reads the header of each video in them whose
shape it doesn't know yet (where the file says its size and turn: at most 2 MB of it, never a frame),
at most 60 each time it loads ahead (the clips' thumbnails among them), from your server only (a
link preview's picture only while link previews are on and only when your server serves it). Once Matty is in the background, loading ahead asks for
nothing more and fetches no more pictures; answers already on their way may still arrive. Nothing
more leaves the phone than when you open those conversations yourself, and the sites pictures come
from see nothing of it.

**When people were last on.** Only on a server whose Matty Plugin is 4.6.0 or newer and whose
admins have turned on **Show when people were last on**. Your server then notes, to the minute,
when each person was last connected to Mattermost from any app (the web, the desktop, a phone,
Matty), also while they appear offline, and answers it to everybody signed in there who is not a
guest: your own time as well as anybody else's. Appearing offline does not hide it; that is the
admins' setting. When you open the profile of somebody offline (never a bot, never your own),
Matty asks your server for theirs once and shows the newer of it and Mattermost's own time as
"Last online"; it keeps nothing of it. While the setting is off nothing is noted, and Matty shows
what Mattermost keeps.

**Downloading a clip.** Only when your server's admins allow clip downloads, for a clip whose
streamer allows them, and only when you tap **Download**. Matty asks your server for the file,
with your session, and saves it in the phone's shared Movies/Matty folder under the name your
server gives it (the streamer, the clip's title and when it was made; a long title is shortened),
where your file manager
and other apps allowed to see videos can find it. It stays there after you sign out; delete it
like any other video. Your server notes that you downloaded that clip.

**Downloading a picture or a GIF.** Only when you tap **Download** with it full screen. An
attachment comes from your server with your session. A GIF or picture from another site is saved
from the copy Matty already has on the phone to show it; if that is gone, it is loaded once more the
same way (from your server's copy or image proxy where it has one, else from that site, which never
gets your session). It goes to the phone's shared Downloads/Matty folder, a picture from another
site under a random name, where your file manager and other apps allowed to see pictures can find
it. It stays there after you sign out; delete it like any other picture.

**Reporting a clip.** Only when you tap the three dots under a clip, **Report this clip** and
then **Report**. Matty tells your server which clip, with your session; your server keeps that
you reported it and when, and shows its admins how many people did.

**Requests the app didn't decide to make.** A picture, a video or a download is an address
somebody else chose. Those are loaded with the session token only (and only for your server's
exact origin), never with the header that marks a request as the app's own, so a post can't make
the app ask a server or one of its plugins for something on your behalf.

**Links and other people's servers.** Settings → Chat has two switches for this. **Ask before opening
links** shows the site a link really goes to before anything opens. A link whose words show another
site's address is always asked about, also with other words around it. There a name counts when it ends
in a country's two letters, or in .com, .org, .dev and the like. What may as well be a file, something in
code or a new sentence ("build.sh", "user.id", "here.It"), or has a rarer ending, counts with www. or
https:// in front, and a number ("1.2.3.4") with https://. A sign that looks like a full stop counts as
one there, and a space too narrow to be seen as none. Words with a mark that can change the order they
are drawn in are asked about as well, when one of them has a dot inside, and the two marks that turn
every letter round are never drawn. **Load pictures from other sites**, switched
off, leaves GIFs and pictures that are not on your server waiting for a tap, so that no other site learns
that you looked, and turns GIF search off. The mark in a picture's corner says which it was: a shield when
your server handed it out, a yellow triangle when it came straight from its site, which then saw your
phone's address. Which site or server that was is kept with the picture in the app's picture cache, and
goes with it.

**Links to videos in other apps.** Matty asks Android whether OpenTubeX or FreeTube is installed. A link to
a video that you tap goes to them as Settings → Chat has it. They get the address and nothing else. Matty
builds it again from its own parts, so tracking parameters stay behind. What they load then, and from
where, is up to them.

**Uploads.** Photos, videos and sound files are uploaded under a random name — 128 random bits as 32 hex
characters, the way MarkOut names its files — so a camera name like `PXL_20261110_221530.jpg`
never reveals when or on what a picture was taken.

**What a photo or video carries.** Before a picture or a video leaves the phone (attached from the
photo picker, the file picker or a share from another app, or made your profile picture or profile
banner), Matty removes what it says about you: where it was taken, when, on what camera, the
embedded thumbnail (which can show the uncropped original), XMP, IPTC and comments. What a file is
comes from its bytes, not its name. JPEG, PNG, WebP and GIF are cleaned without re-encoding, so the
picture is exactly the same; the only thing kept is which way up it is (and its colour profile). An
Ultra HDR photo goes as its ordinary picture, without its HDR gain map, and the hidden video of a
motion photo stays behind. HEIC, AVIF, DNG and any other picture the phone can read are drawn again
from their pixels, as a WebP or a JPEG (one with see-through parts as a PNG). What is drawn again
carries nothing but the picture and its colours.
A photo from the photo picker or a share is made smaller in the same way, and a PNG from there may
be written again as a WebP with the same pixels, unless it has see-through parts (Settings › Chat ›
Photo quality; Original skips both). An AVIF made for the test of that format is drawn from the
pixels too. MP4, MOV and 3GP videos are cleaned in place without re-encoding: their location, maker,
XMP and dates are blanked, in a recording made in fragments too, and so are the padding some cameras
write in and the names of its tracks and encoder. What such a video holds beside its picture and
sound goes whole: a drone's or an action camera's positions, a phone's own readings, what a dashcam
writes between the frames, a time code, chapters, and subtitles, since some cameras write positions
as those. An older mark that a video is a 360-degree one goes too. What a camera draws into the
picture, or what a camera or an encoder writes inside the picture's own stream, stays. A picture or
video that can't be cleaned, or that the phone hasn't the free space to clean, isn't attached, and
Matty says so. A video from the photo picker or a share is first made smaller on the phone, as an
MP4 (Settings › Chat › Video quality; Original skips it). What that writes carries only which way up
the video is, none of the original's location, maker, XMP or dates, and it is cleaned as above all
the same. A WebM or MKV video from the photo picker or a share goes as that MP4; one the phone can't
read goes as it is, without its tags. The copies Matty works on stay in its cache folder only until
the upload is over, removed or failed; any left behind by a Matty that was stopped are deleted when
it next starts. Sound files (MP3, AAC, FLAC, WAV, AIFF, OGG), and WebM and MKV videos picked with
the file picker, lose their tags, dates and cover art too, without a change to what plays. A WebM or
MKV keeps its subtitles, and one that can't be cleaned isn't attached; a sound file that can't be is
attached as it is, and Matty says so before you send it. Other formats (AVI, say) and documents (a
PDF, say) go as they are, with whatever they contain. Your own picture's or video's size and turn
are read on the phone before it is sent, so its tile has its shape at once; only the shape is kept,
as for other people's files: a picture's in memory, a video's on the phone with the other videos'
shapes, wiped at sign-out.

**The microphone (voice channels).** Matty asks for the microphone the first time you join a
voice channel unmuted, unmute in one, or tap Record to make a sound for the soundboard (below), and
never otherwise; refused in a voice channel, you stay in the channel listening, shown as muted. For
voice it records only while you are in a voice channel and not muted or
deafened (nor held by a phone call, nor muted by the voice server): muting lets go of it, and
Android's microphone indicator goes out. While it records, what it hears goes, encrypted (DTLS-SRTP),
to Matty Plugin on your server, and only there; the plugin passes it on (with Matty Plugin 4.4.0,
only while the voice server holds you neither muted nor deafened), as it is, over TLS to the
voice (Mumble) server your server's admins set up, which plays it to the people in your channel.
The plugin never decodes it and keeps none of it; what the voice server does is up to its admins.
The voice server knows you as `<your username> (Matty)`, or `<your username>.matty` on a voice
server that refuses that name, in the channel you are in, and sees your server's address, never
your phone's. To connect, Matty tells Matty Plugin on your server the addresses this phone has on its
networks, the local ones included, and the plugin uses them only for that connection. Muting,
deafening and moving are told to your server. While
you are in voice a notification says so, with Mute and Leave, and swiping Matty away from the recent
apps leaves the channel.

**The local network.** Android 17 keeps apps from the devices on the network the phone is on until
you allow it (under **Nearby devices** in its settings). Matty asks only when it is needed to reach
your own server: at sign-in to a server at a local address, and by an **Allow** you tap where such a
server, a stream or a voice channel wasn't reached. A server on the internet never needs it. Allowed,
Matty still talks only to the addresses it talked to anyway: it doesn't look for devices on your
network.

**Connecting Twitch, Steam or Hytale.** Only when you tap **Connect** and then **Continue**, on a
server whose admins offer it. Matty opens that service's own sign-in page in a window inside the app:
`id.twitch.tv`, `steamcommunity.com` or `connect.accounts.hytale.com`, and the pages those lead to
(Hytale's uses a check from `challenges.cloudflare.com`). They are contacted from your phone, so they
see its address, as in any browser. Your password goes to them and never to Matty, which gives the
window none of your server's sign-in, no way to read files and no way back into the app, shows the
site you are on in its bar, and opens https pages only. Like the GitLab window and the Twitch player,
it has Google Safe Browsing on: on a phone whose WebView does that, the addresses it opens may be
checked with Google. When the service sends you back, Matty does not open that address but hands its
answer to the server you asked, and to no other; that server finishes the connection, which only the
phone and the session that started it can do. The window's cookies and storage are wiped before it
opens and when it closes. What your server then keeps is up to Matty Plugin (its own documentation
says what); you can disconnect at any time, also when your stream is no longer linked. From Matty
Plugin 4.18.0, on a server whose admins have achievements on, each of the three also gives you an
achievement while it is connected, such as "Connected Steam". It says that you connected an account
there and nothing about it. People who can open the panel see it, and everybody on the server does
only if you choose to show it beside your name.

**Your stream key.** Your server knows it; the phone doesn't need it. Matty Plugin 4.11.0 and newer
can answer Matty without it, and Matty asks for your own stream and accounts only from a server that
can. The bearer token you type to link your stream is sent once and not kept, and the window is kept
out of screenshots while it can be read.

**A bearer token your server makes.** On a server whose Matty Plugin is 4.15.0 or newer and makes them,
**Set up streaming** has the server make your bearer token, which the server then keeps. The phone gets
it only when you tap **Show**, **Copy** or **Make a new one**, holds it in memory while it can be read,
for 15 seconds at most, and never writes it down. A copy you make goes to Android's clipboard, marked as
a secret, so that Android doesn't show it and keyboards that heed the mark don't remember it. From Matty
Plugin 4.16.0 a system admin can have the server look after a token that you were given by hand, which is
then kept and shown to you in the same way, and can have your token replaced. Matty never shows an admin
anybody else's token.

**Making a clip, a sound or a plan.** A clip is cut on your server from what it keeps of the stream;
the phone sends where it starts and ends and its name. A sound for the soundboard is made on the
phone: a recording is in memory only, a copy of the part of a file you work on is in the app's cache
until you close the page, and only the finished sound goes to your server, with its name and emoji,
never the file or its details. Words you type to find a movie, a show or a game go to your server,
which asks TMDB, Steam or IGDB; the phone contacts none of them unless you tap a link to their page.

**Your free times.** Only on a server whose Matty Plugin is 4.14.0 or newer, and only what you enter
yourself in **Your free times**: when you are free in a usual week, your time zone, and your
holidays, with the time zone you are in on those you are free on. Nothing is sent before you tap
**Save**, and then to your server alone, where the plugin keeps them, as the times at which you are
not free. People with a linked stream, and members who may join plans, learn from it that you are
counted, when you are free, on which days you are away on holiday, and what your clock reads (on a
holiday you are free on, the clock where you are then); not where you are away to, and never what you
entered. Somebody who asks about many times can still see from the answers when you are usually free.
From Matty Plugin 4.16.0, on a server whose admins have achievements on, having them saved also gives
you the achievement "Added free times", which shows everybody on the server that you added some, and
nothing about them. The phone holds your free times in memory only, and never receives anybody
else's. While you look at Plans or choose a time for one, the phone sends its own time zone, the time
you chose and the plan you are moving, so that the answer is in your days. **Remove my free times**
asks first, and then deletes them on the server at once; the achievement goes with them.

**What a banner shows and what it sends.** You choose the part of a picture that shows as your
profile banner (a Matty Plugin feature). A still picture is cut to that part on the phone, so the
rest of it never leaves.
A GIF is sent whole, since cutting it would mean encoding it again, and the plugin keeps the part to
show beside it: every Matty draws only that part, but the whole GIF is on the server, where
anybody signed in to it could load it.

**What a picture behind your name sends.** The same holds for the picture behind your name in the
member list (a Matty Plugin feature): a still picture is cut on the phone to the part you choose
and sent as a small WebP (a JPEG to an older plugin) of at most 600 by 100 pixels, without where it
was taken or on what; a GIF is sent whole with the part to show. Anybody signed in to the server
could load it. The colors you choose are kept by the plugin with your account.

**Levels.** Only on a server whose Matty Plugin is 4.8.0 or newer and whose admins have levels on.
Matty sends nothing for them: the plugin works them out on your server from the messages posted
there, and Matty only reads everybody's level, the rank and progress on a profile and the Chat board.

**Checking the app and the plugin.** How this copy of Matty is signed is read from Android on
the phone, and sent nowhere on its own. Whether your server's Matty Plugin is a signed release is
checked on the phone from what the server sends (`GET /api/v1/release`); nothing is sent for it.
When the server's admins have the app check on (it is on unless they switch it off), Matty proves
itself to that server, and to nobody else, once per session and app version: it asks the server
for a challenge, the phone's secure hardware makes a new key for it and a statement about it,
signed back to Google's attestation roots, and the key is deleted at once. What goes to the server
is the challenge, the address Matty reaches it at, and that statement (the key's certificate chain),
which says: that it answers this challenge for you at this server; which app asked
(`ceo.villa.matty`), its version, and the SHA-256 of the certificate it is signed with; whether the
key is in StrongBox or the trusted environment; whether the phone's bootloader is locked and its
system verified, with the digests of its boot key and of the system it booted; its Android version
and security patch levels; and, above it, the certificates that link it to Google's root. Beside it
goes what Matty reads of itself (its package, version, and its signing certificates' SHA-256s,
labelled as its own word). No serial number, IMEI, phone number or other identifier of the device
is asked for, and Android leaves them out unless an app asks. The server checks it without contacting anybody (its copies
of Google's revocation list and of GrapheneOS's keys ship with its release) and keeps, for that
session, for 30 days at most or until the session ends: whether it passed and why not, when, the app's
version, the security level and boot state, what the app said of itself, and, when it passed, the
certificate digest it passed with and, for a phone whose system is signed with a key of its own
(GrapheneOS's, say), that key's digest. Its admins can see that list; the chain itself is not kept.
From Matty Plugin 4.14.0, on a server whose admins have achievements on, a pass with Matty's own
certificate also gives you the achievement "Official Matty for Android". The server keeps for good
that you have it and since when, and shows everybody on it that you do.

**Installing a plugin update.** Only for a system admin of a server, and only when they tap
**Install** beside "Matty Plugin 4.5.0 is available" and say yes: Matty asks that server's Matty
Plugin for the release's bundle (which the plugin downloaded from GitHub and checked), keeps it in
its cache folder only until it is handed on, and uploads exactly those bytes to that same server's
plugin upload, with your session. Nothing goes anywhere else. The file is removed at the end
whatever happens, and one left by an app that was stopped in the middle is removed when the app
next starts. The Admin page's Matty Plugin card asks the same server's Matty Plugin how its
updates stand, and **Check now** asks it to look on GitHub; both requests go to that server only.

**Admin actions.** Only for a system admin, and only on the server they are signed in to: every
action (signing somebody out, a reset email, a new password, two-factor, deactivating, the system
admin role, removing from a team) goes to that server's own Mattermost API, which checks the admin's
permissions. Each is one request, except two. A new password is sent in one request and, when **Also
sign them out everywhere** is on, a second one then signs them out everywhere. A change to the
system admin role reads their roles first, then sends the new ones. An admin sees the people they
search for with their email addresses, and a person's sessions with the device each was made on and
when it was last used; Matty keeps none of it once the page closes, and never reads a session's
token. A password typed or made on the phone is sent once, in the body of the password request, and
is not kept: the field is cleared the moment the server answers, it is never saved with the app's
state, password managers are kept from filling or saving it, and the window is kept out of
screenshots and the app switcher while it shows. A password made with **Make one** is copied only
when the admin taps Copy, marked as sensitive so the clipboard does not show it.

**The plugin's settings and people.** Only for a system admin, and only to that server's Matty
Plugin, which checks it. A password or key typed in Plugin settings is in memory until it is saved or
discarded, never on the phone's storage. **Test these settings** sends it to that server before you
save, which uses it for the test and does not keep it. One that is saved already is never sent to the
phone, and the page is kept out of screenshots. The settings file and the airtime export stay in the System Console,
as they hold keys. The pages about people show what the System Console shows (who is let in, who made
or reported clips, who connected an account); Matty keeps none of it once you leave the server. The
preview of an announcement loads the pictures you typed the addresses of. A picture uploaded for one
loses its hidden details first, and can be opened by anybody who has its address, as the page says.

**Watching Twitch inside Matty.** Only when your server's admins have turned on **Play Twitch
streams inside Matty** in its Matty Plugin, and only when you tap a Twitch stream. Matty then asks
your server for a page of its own, and that page shows Twitch's official player from
`player.twitch.tv`. While you watch, Twitch's player contacts Twitch's own servers (`twitch.tv`
and the hosts its video, pictures and ads come from) directly from your phone: Twitch sees your
address, the channel you watch and your server's name, and may keep cookies and site data in
Matty's own web views (nowhere else on the phone) until you sign out, when Matty wipes them. The
files the player caches are deleted when its screen closes. Matty sends Twitch nothing of yours,
and the player cannot reach anything else in Matty. The player's web view has Google Safe Browsing
on: on a phone whose WebView does that, the addresses it opens may be checked with Google.
Closing the screen, or minimising Matty, stops it. Otherwise a tap opens the channel in
OpenTubeX (above), the Twitch app or your browser instead: when that setting is off, when the plugin is older than
4.6.0, when your server's Site URL is one Twitch's player refuses, when the plugin keeps you
locked or you may not watch its streams, and when Matty reaches your server under a name other
than its Site URL's.

**Everything else.** Matty connects to the servers you add, plus Giphy when you open the GIF
picker (trending once, and a search only when you stop typing or press Search; what it found is kept only while
the picker is open; or your server in its place, see below), Twitch while you watch a Twitch stream inside Matty (above), the sign-in pages of GitLab, Twitch, Steam or Hytale while you use them (above), GitHub in a browser tab when you tap **Get the update** or a line saying a newer Matty
Plugin is out, and to the sites that pictures in messages live on: a picture somebody posts or links to
from another site is loaded from that site, which shows it your address and when you looked
(never your sign-in). If your server's image proxy is on (System Console › Environment › Image
Proxy), those pictures come through your server instead, and the other sites see only it; we
recommend turning it on. If your server's Matty Plugin keeps copies of such pictures (4.12.0 or
newer, off until an admin switches it on), Matty asks your server for its copy first, whether or not
the image proxy is on. The other site is then asked by your phone only when there is no copy and no
image proxy, and in the first moments after you sign in, before your server has said that it keeps
copies. Your server is told the address of the picture you look at, as it is with the image proxy. YouTube and Spotify links show as cards made from your server's link preview. Their
pictures load as any link preview's picture does: from YouTube's or Spotify's picture servers, or
through your server when it has a copy or its image proxy is on. Matty opens YouTube or Spotify only when you tap a
card, and then in their app if you have it. A YouTube link opens in OpenTubeX or FreeTube instead if you have
one of them (above). With push notifications on, the UnifiedPush app you chose, and the push server it uses, carry them
as above. No analytics, no crash reporting, no third-party SDKs that phone home. Links in messages
open only if they're web or mail links. Notification actions are bound to the server they came
from.

**GIF search.** With Matty Plugin 4.14.0 or newer on your server, the server asks Giphy in your phone's
place, unless an admin switched that off. Giphy then sees the server, a key and what is searched for, and
not your phone, and the previews come through the server too. The key is the server's, or your own if you
typed one in Settings: Matty then sends that one to your server. The server keeps what was searched for,
what was found and the previews for a while, unless an admin switched that off, and not who searched. The
log of a proxy in front of your server can hold what was searched for, the key your phone sent, and your
address. When the server can't reach Giphy, Matty says so and doesn't ask Giphy itself. It does once the
server answers that it no longer asks Giphy, also in the moment its plugin starts again. Without all
this, Matty asks Giphy from your phone, which shows Giphy your address and what you search for. The
previews stay in the cache of pictures like any other picture. A GIF that was sent is a picture from
another site, as above.
