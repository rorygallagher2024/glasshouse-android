# Glasshouse for Android

A phone app for [Glasshouse](https://github.com/rorygallagher2024/glasshouse),
the dashboard for rooted LG webOS TVs. It keeps a list of TVs and opens each
one's web dashboard full screen. The dashboard itself is the same page a browser gets;
the app adds the list with each TV's online status, turning a TV on, and the
file picker the sideload tab needs and saving the files the dashboard makes. It runs on Android 7.0 and later.

It is on [Google Play](https://play.google.com/store/apps/details?id=org.glasshouse.android).

On first launch an introduction explains that the TV needs the Glasshouse
server installed, with a link to the
[installation guide](https://rorygallagher2024.github.io/glasshouse/install/).
The About screen links to the source, the documentation and the
[privacy policy](PRIVACY.md).

The app follows the dashboard's look: monochrome, Manrope type, and black or
light grey to match the phone's theme. On a TV's dashboard the header and the
navigation bar take the page's own background, so they follow the dashboard's
theme setting too.

<p align="center">
  <img src="play-store/phone/screenshot-1-intro.png" width="160" alt="Introduction: the TV needs the Glasshouse server">
  <img src="play-store/phone/screenshot-2-tvs.png" width="160" alt="The TV list, with LG C2 online">
  <img src="play-store/phone/screenshot-3-dashboard.png" width="160" alt="A TV's dashboard, Control tab, full screen">
  <img src="play-store/phone/screenshot-4-metrics.png" width="160" alt="The Metrics tab">
  <img src="play-store/phone/screenshot-5-oled-care.png" width="160" alt="The OLED Care tab">
</p>

## Adding a TV

Scanning any QR code on the TV's dashboard adds that TV, token included: the
codes are links to the web dashboard and carry `k=<token>` when one is set.
Scanning a TV already in the list updates its token. A TV can also be added by
address; a bare host gets the server's default port, 8080.

A third way, Find TVs on this network, lists the Glasshouse TVs that answer
and are not in the list yet, named as the TV names itself. It sends an SSDP
search, which LG TVs answer naming webOS, and asks every address on the
phone's subnet (its /24 at most) too, for a TV that does not answer SSDP. A TV
with a token set answers "bad or missing token", which still identifies it;
the saved tokens are tried on it, and failing those its QR code supplies one.

Once a TV answers, the app keeps the MAC address it reports in `/api/stats`.
A TV that has moved to a new address is recognised by it. While a saved TV
with a known MAC is offline, the app runs the SSDP search at most every two
minutes, and a TV whose MAC matches takes its new address, keeping its name
and token. Scanning its QR code again, or adding it by the new address, does
the same. A fixed address for the TV on the router avoids the move altogether.

On a TV with a password, the dashboard opens on its sign-in page. The app's own
requests (the list, the tile, power and volume) send the cookie that signing in
leaves in the WebView, so signing in once covers them all, for 90 days or until
the password changes. Until then the card and the tile say Sign in needed.

The list, tokens included, stays in the app's private storage and is left out
of Android backups and phone-to-phone transfers.

## The TV list

Each TV is a card: its model number, the name given to it, its power state,
and, while it is on, what is on screen and its volume, with the remote's volume
steps and mute. Every card has Turn on or Turn off, which works from the list
without opening the dashboard, and Open dashboard. Turning off is the remote's
power key, through the server's `powerOff`. A TV that answers also has a
Remote button under its volume, which opens the dashboard's remote on its own
(`?view=remote`): playback, volume, the D-pad, the pointer and the keyboard.

The list opens on each TV's last state seen, faint until the TV answers again,
and pulling it down asks every TV at once rather than waiting for the next
round, every 15 seconds.

A Quick Settings tile turns one TV on and off: the one chosen with Use for
Quick Settings tile in its card's menu, or the only one.

A home screen widget opens a TV's remote in one tap: choose the TV when
placing it, and reconfigure it from the widget to change the choice.

## Turning a TV on

> [!IMPORTANT]
> A TV that is off can only be turned on from the phone with Wake-on-LAN
> switched on: in the dashboard's Advanced tab under Power, or in the TV's own
> settings as "Turn on via Wi-Fi" ("Mobile TV On" on older models). The app
> reads the setting while the TV is on, and a TV's card says when it is off.

A TV can answer while dark: in Active Standby finishing panel maintenance,
held there by Always-on, showing Always Ready, or with its screen off. The
list shows such a TV with the server's name for the state and a ring rather
than a dot, and a power button; turning it on asks the server's own `powerOn`.

A TV that does not answer is off or in plain standby. If its MAC is known, it
gets the power button too, and a Turn on button in place of its dashboard.
Both send Wake-on-LAN to the phone's subnet broadcast, the all-ones broadcast
and the TV's last address, every five seconds for up to a minute, until the
server answers. The TV only listens with "Turn on via Wi-Fi" ("Mobile TV On"
on older models) switched on; the app reads that setting while the TV is on
and says so when it is off.

## Local network permission

Android 17 asks before an app reaches devices on the local network. The app
asks on launch; refused, the list shows a banner to ask again, which opens the
app's settings once Android stops showing the prompt.

## Building

```sh
./gradlew testDebugUnitTest assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. The `android`
workflow builds the same on every push and pull request and keeps the APK as an artifact. Those builds are signed with each runner's own
debug key, so a newer one only installs after the older one is uninstalled,
which clears its list.

## Releasing

Release builds are signed with the Play upload key. Locally, a
`keystore.properties` beside this README names it (the file and any keystore
are gitignored):

```properties
storeFile=/path/to/upload.jks
storePassword=…
keyAlias=upload
keyPassword=…
```

`./gradlew bundleRelease` then writes the bundle for Play to
`app/build/outputs/bundle/release/`.

The `release` workflow does the same on GitHub, from the secrets
`UPLOAD_KEYSTORE_BASE64` (the keystore, base64-encoded),
`UPLOAD_KEYSTORE_PASSWORD`, `UPLOAD_KEY_ALIAS` and `UPLOAD_KEY_PASSWORD`.
Pushing a tag `v<versionName>` builds the bundle and an APK (named
`-sideload.apk`) and attaches both
to a GitHub release; the tag must match `versionName`, and `versionCode` must
go up with every upload to Play. The release notes are the tag's message,
written for people using the app, followed by a line on Google Play and the
sideload APK:

```bash
git tag -a v0.7.0 -m "**Headline.** What changed, in a sentence or two."
```

A tag without a message gets GitHub's list of merged PRs instead. Running the workflow by hand builds the same
files as an artifact without a release.

## Store listing

`play-store/` holds the Play listing's graphics: the 512 px icon (from
`icon.svg`), the 1024×500 feature graphic (rendered from
`feature-graphic.html`, which uses the app's own fonts), and the phone
screenshots at 1080×2160, the longest Play accepts at that width.

## Platform notes

The dashboard is plain HTTP on a LAN address, so the network security config
allows cleartext everywhere: a domain list cannot name every private address.

Links to other sites open in the phone's browser; only the TV's own origin
stays in the app. The app adds `Glasshouse-Android/<version>` to the WebView's
user agent.

A TV's dashboard is full screen: the system bars are hidden until swiped in
from an edge. The only control is a back button in the strip beside the
camera cutout, space the page could not use; on a screen without a cutout the
strip is the button's height. Switching TVs is done from the list.

A dashboard's controls sit in a bar along the bottom, within a thumb's reach:
TVs, back to the list, and on a phone the dashboard's own section menu, named
after the section on screen. The dashboard hides its own menu bar when it finds
the app's name in the user agent and a `navState` method on the app's
JavaScript bridge, and reports through it whether its sections are a drawer,
the section's name and whether the drawer is open; the app calls the page's
`openNav` and `closeNav`, and Back closes an open drawer first. A dashboard too
old to do this keeps its own bar. The bottom bar makes way for the keyboard.

While the dashboard's remote is on screen, on its own or in the dashboard's
Remote modal, or its Control tab is, the phone's volume keys step the TV's
volume through the server's `volumeStep`, as the card's buttons do: one step a
press, and about six a second while held. The page says when its remote opens
and closes with `remoteState(open)` on the app's bridge; for a dashboard that
does not, an address with `view=remote` counts. It names the tab on screen by
its key with `tabState(tab)`. Otherwise the keys are the phone's own.
Pull-to-refresh is off while the remote is showing, so a downward drag on its
touchpad stays with the page instead of reloading it. The
app holds the `VIBRATE` permission so the remote's `navigator.vibrate` buzz on
each press works in the WebView.

The remote's Motion pad moves the TV's cursor as the phone is pointed, as a
Magic Remote does. Browsers give a page the motion sensors only over https,
and the dashboard is served over http, so the app reads them instead: the
gyroscope and gravity sensors run only while the pad is held, between the
page's `motionStart()` and `motionStop()`, and `motionRead()` answers the
radians turned left (about the vertical, as gravity has it) and tilted up
since the last read. `motionAvailable()` is false on a phone without a
gyroscope, and the dashboard then leaves Motion out.

The dashboard saves a backup, a log, picture settings or a screenshot by
clicking a download link to a blob, which a WebView ignores. The app takes that
click, passes the file over its bridge with `saveFile(name, type, base64)`, and
opens Android's save screen, so it needs no storage permission. This needs
nothing from the dashboard, so it works with any version.

Pulling down at the top of a dashboard reloads it. A TV behind HTTPS with a
certificate the phone does not trust is reported as such rather than as
offline; the page is never loaded past a certificate error, since it would
carry the token.

WebView timers are paused while the app is in the background, which stops the
dashboard's polling.
