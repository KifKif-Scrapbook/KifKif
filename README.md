# KifKif – Scrapbook

*A private, hand-drawn scrapbook for the little things in life, to share with your favorite person or keep just for yourself ♥*

<p align="center">
  <a href="https://github.com/KifKif-Scrapbook/KifKif/releases/latest/download/KifKif.apk">
    <img src="docs/download_kifkif.png" alt="Download KifKif for Android">
  </a>
</p>


## About

**Kif-kif** is an Algerian expression meaning literally *"same same"* and it also implies *together* : the kind of thing you say to someone you're completely in sync with. *"I found this cool place! Let's go, kif-kif!"*

KifKif is a small Android app for two people. Each of you keeps a scrapbook of the places you want to visit, links worth sharing, photos, little notes and upcoming events, and you can browse each other's collection. There's no account, no server and no internet involved: your phones talk to each other directly, over your own Wi-Fi.

You can also use it on your own, as a personal scrapbook ♥

## 📱 Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="180" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="180" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="180" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="180" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="180" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="180" />

</p>

### Why I made it

I kept losing track of all the places I wanted to go with my special person, scattered across too many apps and accounts. I wanted one cozy place to keep them all, with no account, no tracking and especially **NO ADS**.

I also wanted to celebrate the moments we share, from a quick coffee or a delicious viennoiserie to big adventures far from home 🚆. Our phones kept filling up with photos we never looked at again, and moments we had almost forgotten we'd lived together. 
KifKif is my way of keeping them special.

### Made by hand (with a little help)

Every tape, sticker, icon and background in the app is hand-drawn by me. The development was AI-assisted.

## Features ✨

- **A scrapbook wall:** places, links, photos, notes and events as paper cards with washi tape and stickers. Up to 3 photos per card (choose the special ones!), up to 10 links per link card, or import a whole trip as separate polaroids.
- **Folders:** binder tabs with their own tape and color, as well as little stacks of sub-folders.
- **Easy to browse:** search, filter by type, rearrange cards, and see your events on a calendar, with reminders.
- **Save from any app:** share a Maps place, a web page, a photo or some text to KifKif and it fills in the details.
- **Share with your person:** pair once with a QR code or an invite sent from afar, then sync on your Wi-Fi or by sending an encrypted file. Their scrapbook appears read-only in its own tab.
- **Make it yours:** hand-drawn backgrounds or your own photo, fonts, your name and a pairing polaroid.
- **Backup** your whole scrapbook in one file. Without pairing, KifKif is simply a personal scrapbook.

## Privacy 🛰

- **No account, no server, no tracking:** the app never contacts the internet, and has no analytics, ads or Google Play Services. Your data stays in the app's private storage.
- **Pairing never sends a secret:** the QR code key is protected by the Android Keystore, and invites sent from afar contain no secret, work once and expire after 7 days.
- **Encrypted sync:** collections and sync files are encrypted with AES-256-GCM using keys derived from the pairing key. Anything received is checked before being saved.
- **Discreet:** notifications show a name and a number, never the content. Backups never contain the pairing key (they aren't password-protected, so keep them safe).

KifKif hasn't been independently audited. If you find a security issue, please open an issue.

### Permissions

| Permission | Why |
|---|---|
| Camera | Scanning a pairing QR code (only while the scanner is open) |
| Internet, network state | Required by Android for any connection, including between two phones on the same Wi-Fi |
| Wi-Fi multicast | Finding the paired phone on the local network |
| Foreground service, start at boot | Optional automatic sync at home |
| Notifications | Optional "new items" notifications and event reminders |

No location, contacts, Bluetooth or storage permissions.

## Install

Android 8.0 or newer. Tap **Download KifKif** above on your phone, open the file, and allow installing apps from your browser if Android asks. Warnings like "file could be harmful" or "Play Protect" are normal for apps outside the Play Store.

To pair, open **Connect** on both phones: one shows a code, the other scans it, or tap **Pair from afar** and send the invite. Automatic sync needs both phones on the same Wi-Fi (guest or public networks may block it), and on some phones KifKif must be allowed to run in the background.

## Build from source

1. Install [Android Studio](https://developer.android.com/studio) (current stable) with JDK 17.
2. Clone this repository and open it as an existing project.
3. Let Gradle sync, connect a phone (Android 8.0+), and run the `app` configuration.

Built with Kotlin and Jetpack Compose. Dependencies: AndroidX, ZXing (QR codes) and Reorderable (arranging cards).

## Roadmap

- Automatic backups (every week, month or 6 months)
- Event reminders for your friend too
- Voice notes
- Your own avatar
- Bluetooth sync for when you're together without shared Wi-Fi
- Groups of friends
- F-Droid release (early 2027)

Ideas and feedback are welcome: feel free to open an issue.

## Credits

- The chunked AES-GCM encryption follows the approach used by [Since Us](https://github.com/DerDieDasLian/sinceus); KifKif's implementation is its own.
- Arranging cards: [Reorderable](https://github.com/Calvin-LL/Reorderable) by Calvin Liang (Apache 2.0).
- QR codes: [ZXing](https://github.com/zxing/zxing) and [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) (Apache 2.0).
- Fonts: Abel, Cormorant, Goudy Bookletter 1911, Oregano and Sniglet (SIL Open Font License), Satisfy (Apache 2.0). Their licences are included in `app/src/main/assets/fonts/`.
- Illustrations: hand-drawn by the author (see License below).
- Notification icon: heart from [Material Icons](https://github.com/google/material-design-icons) (Apache 2.0).

## License

- **Code:** [GNU General Public License v3.0](LICENSE).
- **Illustrations** (tapes, stickers, icons, backgrounds and the app icon, in `app/src/main/res/drawable-nodpi/` and `app/src/main/res/mipmap-*/`): © KifKif-Scrapbook, licensed under [Creative Commons BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). You may share and adapt them for non-commercial purposes, with credit, under the same license.
- **Fonts:** under their own licenses, included in `app/src/main/assets/fonts/`.
