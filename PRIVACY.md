# Privacy policy

Glasshouse for Android collects no personal data. It has no accounts,
analytics, advertising or crash reporting, and sends nothing to the developer
or to any third party.

## What stays on the phone

The app keeps a list of the TVs added to it: a name, the TV's address, the TV's
MAC address and Wake-on-LAN setting as the TV reports them, and, where the TV
has one, its dashboard access token. The list is held in the app's private
storage, is excluded from Android backups and from transfers to a new phone,
and is deleted when a TV is removed from the list or the app is uninstalled.
Beside it the app keeps each TV's last state seen (on, standby or offline, what
was on screen and the volume) to show when it next opens, stored and deleted
the same way.

Signing in on a TV that has a password keeps a sign-in cookie from that TV,
never the password itself. The cookie stays in the app until it expires after
90 days or the app is uninstalled.

## Network

The app connects only to the TVs in its list, on the local network, to show
each TV's Glasshouse dashboard. That dashboard is served by the Glasshouse
server running on the TV itself. Turning a TV on sends a Wake-on-LAN packet,
which carries only the TV's MAC address, to the local network. Links to other
sites, including those on the About screen, open in the phone's browser.

## Camera

The camera is used only to scan a QR code shown on a TV's dashboard. The image
is read on the phone; nothing from the camera is stored or sent anywhere.

## Changes and contact

Changes to this policy are made in this file, and its history is in the
repository. Questions can be raised as an issue at
https://github.com/rorygallagher2024/glasshouse-android/issues.

Last updated 23 December 2026.
