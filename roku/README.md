# CloudStream Roku — experimental 0.4

Companion channel for the Android fork. GPL-3.0, as in the repository root.
No extensions or content are bundled. Only select providers for which you have
permission to share the content. This channel does not circumvent access controls.

## Install
1. Install the Android APK built from this PR (prerelease debug).
2. Extract the outer GitHub Actions artifact **CloudStream-Roku**, keeping the
   inner **CloudStream-Roku.zip** intact.
3. Enable Roku developer mode (Home x3, Up x2, Right, Left, Right, Left, Right).
4. In the phone browser, open the Roku IP, log in as rokudev and upload the ZIP.
5. On Android open Settings > CloudStream Roku, select authorized extensions,
   and activate sharing. Open CloudStream Roku on TV and select Procurar celular.
6. On Android select Conectar beside the Roku; enter the six-digit PIN on TV.
7. Confirm both Android Settings and the Roku title say 0.4. Old bridge versions
   cannot pair with the new channel. Stop the old sharing service first.
8. If playback fails, use Testar player (MP4), Testar HLS (480p) or Testar HLS (adaptativo) in the TV menu. These play
   public developer sample streams from MDN and Mux (Big Buck Bunny), independent of add-ons.
   Android displays the most recent extraction counts without exposing URLs or credentials.

## Architecture and compatibility
Android uses the installed APIRepository for home categories, paginated
search, details and link selection. The TV displays the provider catalogue,
episodes/seasons/dub status, quality choices and the Roku native player.
Bookmarks and playback positions use the existing Android account data.
The local server is opt-in, foreground, limited to one paired IP, random
128-bit session token and a two-minute PIN with five tries. Account or Wi-Fi
change invalidates the session. Local HTTP is not encrypted; only use a
trusted private LAN. Stop the service to revoke access.

Playback uses Roku's native direct HTTP(S) transport for compatible authorized
MP4, MKV, HLS and DASH sources, including video add-ons that return ordinary
castable video links. HTTPS sources can include ordinary non-sensitive HTTP
headers (Accept, Accept-Language, User-Agent, Referer and Origin). Credentials,
unknown headers, DRM, extractor verification, torrent, separate audio and
playlist concatenation are not forwarded. The casting flag is respected; no
retry as a non-casting client. No streaming proxy or credential transfer.
Some extensions will not work. Diagnostics count returned and rejected links. Internet is required
for online video and extension APIs. Roku native track options depend on
the device and media. The phone must remain available for catalogue operations
and sync. There is no guarantee of hardware compatibility until physical testing.

Current limits: 120 results per category/page, 1200 episodes per title,
50 compatible links, 20 external subtitles. Reopen details to refresh Android
progress and bookmarks. History updates occur during playback and when ending.
No automatic reconnection after sharing is disabled. Direct video links may
continue playing on TV after the phone disconnects.

## Build
Run the CloudStream Roku workflow. Android uses the existing Artifact Build
workflow. No changes to the core extension SDK or existing Android player.

Version 0.4 lists provider categories without remote requests; only the selected category is fetched, with page navigation and a short bounded in-memory TV cache. Back from details uses the existing card snapshot. HLS/DASH start with a conservative 1200 Kibps ceiling (not a permanent bandwidth cap). Playback uses a dedicated HTTP agent and reports buffer underruns. Fixed 480p and adaptive public HLS samples help distinguish stream-specific issues from device/network limitations.
