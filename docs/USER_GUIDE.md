# Universal Media: user guide

Free, private, no account. Everything stays on your phone and your own Wi-Fi.

## Install and update

- **Phone:** open https://github.com/bkruskie/Glass-Viewer/releases/latest/download/UniversalMedia.apk on the phone and install it. New versions install over the old one; your library and settings stay.
- **If install is blocked:** Samsung *Auto Blocker* (Settings › Security and privacy) or Google *Play Protect* may block apps from outside the Play Store. Allow this one install, or turn the blocker off while installing.
- **Android TV / Google TV / Fire TV (optional):** install `UniversalMediaReceiver.apk` from the same release page on the TV to mirror your phone's screen to it.

## Browser: find and save video

The phone's **Back button** goes back through the page history, and closes a tab opened from a link (returning to the previous page) instead of leaving the app.

1. Open **Browser** and go to any site.
2. When a page has video or audio, a **media** button appears with the number found.
3. Tap it to see each source (the small round button can be dragged anywhere and stays there) with a **preview picture**, grouped by quality (resolution, bitrate, estimated size, length). Tiny files (a few hundred KB) are usually hover previews, not the full video; the picture helps tell them apart.
4. Choose **Play** to watch now or **Save** to download.

When a page has several videos (a shorts-style feed, for example), the media sheet shows a **Save all** button that downloads them in the order listed — the one you're watching first, then the rest. The video on screen is shown at the top under **Playing now**, even on feeds that load several ahead; if the app can't tell which one it is, the list has no *Playing now*, so check the picture and length (the closest lengths are listed first, and **Copy details** gives you something to send when reporting it).

**Filter by format or resolution:** tap the chips at the top of the media sheet (MP4, HLS, 1080p, 720p…) to list only those; **Save all** then saves just those. Your choice is remembered; **Show all** clears it. The video on screen always stays listed. MP4 still comes first when nothing is chosen.

Downloads that include separately-delivered sound (common with HLS and DASH streams) are joined back together so the saved file has audio.

The app looks at the requests a page makes, the stream links in its code, and what the page declares about its own video (the tags sites use for link previews and search engines), so the media button often lights up before you press play. On ordinary video pages without a built-in integration, it can also read the progressive video files its player lists (MP4, WebM, MOV, MKV, FLV and more) and the page's own HTML for the video it declares (Open Graph, schema.org, `<video>` tags, common players), so detection reaches a wide range of sites. **Reddit** videos (v.redd.it) are picked up from a post link or a shared v.redd.it link.

**Playing in other apps (optional):** turn on *See what other apps are playing* (Settings, or the card on the browser start page). The start page then lists what other apps are playing; tap one to open its link when the app shares one, or to search the web for it. Android only shares titles, not the video itself; the permission is called *Notification access*, and Universal Media never reads your notifications.

**Save without leaving the app you're in:** in any app, tap Share › **Save video**. Universal Media checks the link in the background and sends a notification: **Save** downloads the best quality, **Choose quality** opens the options. If the site only shows its video in a browser, the notification opens the page for you.

**Sites' own Download buttons** (Vimeo, Google Drive, your own cloud storage…) save straight into your Library when the file is a video or song.

**Your own YouTube videos:** YouTube lets owners download their uploads from YouTube Studio (Content › ⋮ › Download; 720p or 360p) or get all of them via Google Takeout. Google usually blocks signing in inside apps' built-in browsers, so do this in Chrome, then add the file with Library › **Add files**.

You can also **share** a link to Universal Media from any app, or open copied links.

**Ads and pop-ups are blocked** (Settings › Browser › *Block ads and pop-ups*, on by default): known ad and tracking networks don't load, pages can't open pop-up windows on their own or redirect the tab to an ad, and links that open a new window open as a new tab instead. The ⋮ menu shows how many were blocked on the current page. Video players aren't affected; if a site misbehaves, turn the switch off.

When a video can't be saved — protected by DRM, or behind a sign-in or paywall — the media sheet says so plainly (“can only be watched on the site”, “sign in on the site first”) instead of showing nothing or saving a broken file. Tap the item to see the reason. Sign in to your own account in this browser and the video often becomes savable the normal way. Each item also has a **Search the web** action that looks the video up by name in a new tab, so you can find it where it may be free or official — handy when it can't be saved here.

## Downloads

- Several at once, with pause, resume and retry. Optionally Wi-Fi only (Settings).
- Saved to **Movies › Universal Media** (music to **Music › Universal Media**), or a folder you choose in Settings, and added to the Library.
- Streams (HLS) are saved as `.ts` files, which play in this app, VLC and most TVs. With **Auto-convert streams to MP4** on (Settings › Downloads, on by default), each saved stream is re-packaged as MP4 right after download, so it's ready for the Roku and other TVs with no extra step. Same quality; the original is replaced only after the MP4 checks out.
- When a download finishes, the app offers to play it.
- If something goes wrong, tap the download, then **Technical details**, and share what it says.

## Player

- Plays high-resolution video (2K/4K) where the phone can; if the main decoder can't, it falls back to another automatically. For a TV or phone that still can't, make a lower-quality copy from the Library (⋮).
- **Drag sideways** anywhere on the picture to move through the video; the time shows as you go. One swipe across covers all of a short video, or a part of a long one.
- **Every saved video can be skipped through.** Some files (often saved streams) come without the index players need; the app makes one when it opens them, without changing the file.
- Swipe up/down on the left for brightness, on the right for volume. Double-tap the sides to skip 10 s.
- **Pinch** to zoom, drag to move around a zoomed picture.
- Toolbar: speed from **0.1× (super slow motion)** to 4×, frame-by-frame step, fit / fill / stretch, loop, and **snapshot** (saves the current frame to Pictures).
- **Subtitles:** the subtitle button adds a .srt, .vtt, .ass or .ttml file; switch subtitles and audio tracks with the CC and settings buttons.
- **Bookmark this moment** (ribbon icon): saves the current spot; saved moments appear as time chips along the bottom — tap one to jump there, long-press to remove.
- **Make a GIF:** with an A–B section set, tap the GIF button to turn that part (up to 6 seconds) into a looping GIF in your library (with no section set, it uses the next 4 seconds) — handy for Shorts.
- **Save a clip:** set an A–B section (above), then tap the scissors to save just that part as a new video in your library — same quality, nothing re-compressed.
- **A/B repeat** (the **A–B** button; the arrows icon loops the whole video): tap once to mark the start, again to mark the end — the player loops that section. Tap a third time to clear. Great with slow-motion for studying a move.
- **Use this frame as the cover** (picture icon): makes the current frame the video's cover, in the Library and on TV tiles.
- **Rotate screen** button: switch between landscape and portrait whatever shape the video is (goes fullscreen; leaving fullscreen goes back to normal). **Turn picture** button: turns the video 90° at a time, for clips recorded sideways; snapshots are saved the way they're shown.
- Turn the phone sideways for fullscreen and upright again to leave it (uses the phone's motion sensor, so it works even with auto-rotate off); picture-in-picture when you leave the app.
- Playlists: Previous / Next and **Up next** appear while a list plays.

**Turning the phone:** the app turns between portrait and landscape on every screen whenever you turn the phone, even with the phone's Auto rotate off (Settings › *Turn with the phone* to switch this off).

## Library

- Everything you download, plus files you add with **Add files**. Search, filter (video, audio, favorites) and **Sort**.
- ⋮ on any item: **Add to playlist**, Rename, **Details** (resolution, codecs, bitrate, where it's saved), Share, Open with…, **Delete** (asks first). Files that live elsewhere on the phone also have *Remove from library*, which leaves the file where it is.
- **Recently deleted:** private files you delete are kept for 30 days. Tap **Undo** right after deleting, or the **Recently deleted** chip in the Library to restore or erase them. They come back with their folder, tags, playlists and bookmarks. They still take up space until erased; **Free up space** (broom) deletes for good straight away. Files outside the app are deleted by Android and can't be restored here.
- **Make a version for TV:** when a TV says the *codec isn't supported* or the *file isn't playable*, ⋮ › *Make a version for TV* makes one in H.264 at up to 1080p, which nearly every TV plays. It isn't a separate library item: with **Share library with TVs** on, the TV gets it in place of the original, under the same name. **Connect › Share library with TVs** also lists every video that may not play, with **Make all**, progress, and **Remove** to free the space. ⋮ › *Details* says whether a video should play on TVs.
- **Make a lower-quality copy:** ⋮ › *Make a lower-quality copy* saves a 1080p, 720p or 480p version for playing or casting a 2K/4K video on a TV or phone that can't handle the full resolution; the original is kept.
- **Make smaller copy to share:** ⋮ › *Make smaller copy to share* re-encodes a video to a smaller, lower-resolution MP4 and opens the share sheet; the original is kept.
- **Folders:** ⋮ › *Put in folder…* sorts items into your own folders (chips above the list; tap a selected folder chip to rename or remove it). *Copy / Move to phone folder…* puts the actual file anywhere on the phone or SD card.
- **Playlists** chip: create playlists, reorder, Play all or Shuffle. **Play all** plays whatever list you are looking at.
- **Tags & note:** ⋮ › *Add tags or note* labels a video your own way; search includes tags and notes.
- **Free up space:** the broom icon in the Library lists your biggest files, marks which you've watched, and removes the ones you tick in one step.
- **Shorts** chip: your short videos, one per screen. Swipe up for the next, down for the previous; each one loops, tap to pause. **Drag sideways** or slide along the line at the bottom to go to any part; double-tap the left or right side to jump 5 seconds. The timer button sets what counts as a short (30 s up to 15 min; 2 min to start), **Shuffle** mixes the order, and the expand button opens the rest in the full player.

## Multi-view: watch several at once

The grid icon at the top of the **Library** opens Multi-view. Pick 2–4 videos and they play together in a grid. One tile carries the sound; tap another tile to switch the sound to it, or use a tile's speaker button to turn its sound on as well and mix. Play or pause them all with the bottom button. The **layout button** (top right) switches between Grid, Stacked, Side by side and Spotlight, and can add a swipeable **Shorts pane** as one of the panels. Each video keeps its own speaker button, so you can turn sound on for any of them (and mix). Tap a tile to enlarge it to full screen while the others keep playing in a strip below: drag sideways on the big video to skip, drag up/down to change its volume, tap it to pause, and tap a strip thumbnail to switch which one is enlarged. The speaker buttons stay available there too, and a mix you've set up is kept. Back returns to the grid. Leaving the app pauses everything; press play to carry on. Four at once is demanding; if a phone can't keep up, use fewer tiles or lower-quality videos.

## Connect: TVs

Your phone and TV must be on the same Wi-Fi.

| Your TV | What to do |
|---|---|
| Chromecast, Google TV, TVs with "Chromecast built-in" | Listed under **Play on a TV**. Tap it and pick a video. |
| Smart TVs with media sharing (DLNA): many Samsung, LG, Sony, Panasonic, Philips | Listed under **Play on a TV**. If it shows under **Other TVs on your Wi-Fi** instead, turn on media sharing in the TV's settings; tap the TV in the app to see where. |
| Roku | Many Roku TVs can't take video sent from apps. Turn on **Share library with TVs** (Connect › More ways), then on the Roku open the free **Roku Media Player** app and choose *Universal Media* › Videos. Trying to play on a Roku that can't take video does this for you. For the whole screen, use Smart View (Roku: Settings › System › Screen mirroring › Prompt or Always allow). |
| Any TV with a web browser | Open the address shown under **Play on a TV** in the TV's browser. |
| Android TV / Fire TV | Install the receiver app for screen mirroring (below). |
| Apple TV / AirPlay-only TVs | Not supported for sending video; use Smart View or HDMI. |

While something plays on the TV, a small remote sits above the bottom bar on every screen (tap the title for the full remote in Connect). This also appears when a **Roku plays from your shared library**: pause/play, back (Instant Replay), a short fast-forward and stop all work from the phone. Connect shows the full remote: play/pause, seek, ±10 s, volume, stop. The phone stays free for other things.

**Share library with TVs** (Connect › More ways): the phone shows up as a media library on your Wi-Fi. Any TV media app that browses DLNA libraries can play from it: Roku Media Player, Samsung and LG media players, VLC, Xbox, PlayStation. Read-only, local network only, off until you turn it on. Each video shows its preview picture in the TV's media app (the same picture as in your Library; videos get one once you've opened the Library after saving them). Saved streams (.ts) play on Roku but can't be paused or skipped there: use **Convert all to MP4** on that card, or **Convert to MP4…** in the Library: tick one or many videos (any that aren't MP4: .ts, .webm, .mkv, .mov) and press Convert. They convert one after another, each showing Waiting / % / Now MP4; you can add more while it runs. Same quality; each original is replaced only after its MP4 checks out. Saved streams (.ts) are converted by the app's own converter, which doesn't use the phone's video tools, so it's fast, exact and can't crash on unusual files (H.264 video with AAC sound, which is almost all of them; H.265 isn't supported yet). Other formats use the phone's tools in a separate process, so a file the phone can't handle can't close the app.

## Connect: mirror your whole screen

- **Receiver app** on Android TV / Google TV / Fire TV: appears automatically; tap it. With receiver 1.1+ and a phone on Android 10+, **sound plays on the TV** too (the app asks for audio permission once; it captures what apps play, never the microphone). Calls and some streaming apps don't allow their sound to be captured.
- **Any browser:** choose the browser option and open the address shown (it ends in a short code) on the TV or computer.
- **Smart View / Screen cast:** your phone's own built-in mirroring (Samsung, Pixel and others); the app just opens it for you, and you pick the TV there. Works with most Samsung and Miracast TVs.
- **HDMI:** a USB-C to HDMI adapter works on phones that support video output.

## Connect: record your screen

Connect › **More ways** › **Record screen** saves a recording of your phone's screen straight into the private library (a **Screen recordings** folder), never the camera roll. Turn on **Record microphone** first if you want your voice in it. A notification shows while recording, with a **Stop** button. Apps that protect their video (most paid streaming) record as a black screen — that's Android's copy protection, which the app doesn't try to get around.

## Connect: Wi-Fi transfer

1. Connect › **Send to a computer or phone** › **Start sharing**.
2. On the computer or other phone, open the address shown in a browser (or scan the QR code).
3. Download files from the phone's library, or drop files onto the page to send them to the phone.

Only someone with that address can connect. Sharing stops when you tap Stop or after 20 minutes without use. Keep the panel open during large transfers.

## Private camera

Open it from the camera icon at the top of the **Library**. Photos and videos are saved straight into the app's private library (a **Camera** folder), never your phone's camera roll, and carry no location data.

- **Photo / Video** switch above the shutter. Tap a photo or GIF in the Library to view it full screen; pinch to zoom.
- If you leave the camera while filming, what was filmed so far is saved.
- **Video:** tap to start, tap to stop; pause and resume while recording; mute the mic before you start.
- **Switch camera** (front/back), **flash**, **grid**, and a **self-timer** (3 or 10 seconds).
- **Tap** the preview to focus; **pinch** to zoom.

## App lock

Turn it on at **Settings › App lock**.

- **PIN:** set a PIN (4+ digits) to lock the app. It's needed every time the app opens or comes back from the background.
- **Device unlock (optional):** the PIN pad shows first; tap the fingerprint key to also unlock with your phone's fingerprint, face or PIN, if a screen lock is set.
- **Decoy PIN:** an optional second PIN that opens the app with an empty-looking library, downloads and download history, recently deleted items, shorts, open browser tabs, bookmarks, browser history and “Continue watching”, for when someone asks you to unlock it. It also stops whatever was playing and hides the lock and privacy settings and library sharing. Your real content is untouched and the real PIN brings everything back, including your tabs.
- **Turn face-down to hide:** lay the phone face-down to jump out of the app, pause what's playing and re-lock it.
- **Block screenshots and recordings:** stops the app's own screens being captured, recorded or shared (this also blocks casting the app's screen). It's separate from the app lock and doesn't affect the app's own screen recorder.

The PIN is stored only as a scrambled hash on the phone, never in readable form, and never leaves the device. If you forget it, clearing the app's data (or reinstalling) resets the lock, but that also removes the private library, so keep a backup.

## Privacy

- **Quiet notifications:** downloads and conversions aren't announced. While the app works in the background Android requires a notification; it only says "Working…" (no titles) and is hidden on the lock screen.
- **Private downloads (on by default):** new downloads, conversions and files received over Wi-Fi are kept inside the app, not in Gallery, file managers or other apps. Settings › Privacy › *Move saved videos into the app* hides ones saved before. Private files are deleted if you uninstall the app: copy out anything you want to keep first (Library › ⋮ › Copy to phone folder).
- **See-through found-media panel:** Settings › Appearance has a slider for how much the page shows through the “Media on this page” panel (0% = solid).
- **App icon and name:** Settings › Privacy: show the app as Calculator, Notes, Weather or Clock, or **Glass** (a frosted, see-through-looking icon with no name). Some phones (Samsung) can't show truly see-through icons; for the best hiding, use **Blend into your wallpaper**: take a screenshot of your home screen, place the square on the empty spot, and the app makes a nameless shortcut from that piece of wallpaper (optionally with a frosted-glass effect). Recent apps shows the same name and hides the screen preview (Android 13+). *Home-screen shortcut with your own picture* adds a shortcut with any photo and name, or no name.

- No accounts, ads, analytics or cloud. Nothing leaves the phone except pages you open and devices on your own Wi-Fi.
- The phone's small servers (casting, transfer, browser mirroring) use random ports and secret addresses, and stop when you stop.
- Settings › Clear browsing data removes cookies, site data, cache and history.

## Problems

- **TV not listed:** check the TV is on and on the same Wi-Fi (not a guest network). Some routers block device discovery ("AP / client isolation"); turn that off on the router.
- **No sound or stuck video:** update to the latest version; then send **Technical details** from the download.
- **The app closed unexpectedly:** next launch shows a report you can copy and send.


### Files you add are private too
With **Settings › Privacy › Private storage** on, **Library › Add files** copies each file into the app and removes the visible original, so it no longer shows in Gallery. If Android needs your permission to delete the originals, it asks once for all of them. **Move saved videos into the app** now also covers files you added earlier from elsewhere.
