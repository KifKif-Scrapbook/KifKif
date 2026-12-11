# KifKif – Scrapbook

*A private, hand-drawn scrapbook for the little things in life, to share with your favorite person or keep just for yourself ♥*

<p align="center">
  <a href="https://github.com/KifKif-Scrapbook/KifKif/releases/latest/download/KifKif.apk">
    <img src="https://img.shields.io/badge/Download%20KifKif-for%20Android-C56565?style=for-the-badge&logo=android&logoColor=white" alt="Download KifKif for Android">
  </a>
</p>


## About

**Kif-kif** is an Algerian expression meaning literally *"same same"* and it also implies *together* : the kind of thing you say to someone you're completely in sync with. *"I found this cool place! Let's go, kif-kif!"*

KifKif is a small Android app for two people. Each of you keeps a scrapbook of the places you want to visit, links worth sharing, photos, little notes and upcoming events, and you can browse each other's collection. There's no account, no server and no internet involved: your phones talk to each other directly, over your own Wi-Fi.

You can also use it on your own, as a personal scrapbook ♥

## 📱 Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="220" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="220" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="220" />
</p>

### Why I made it

I kept losing track of all the places I wanted to go with my special person, scattered across too many apps and accounts. I wanted one cozy place to keep them all, with no account, no tracking and especially **NO ADS**.

I also wanted to celebrate the moments we share, from a quick coffee or a delicious viennoiserie to big adventures far from home 🚆. Our phones kept filling up with photos we never looked at again, and moments we had almost forgotten we'd lived together. 
KifKif is my way of keeping them special.

### Made by hand (with a little help)

Every tape, sticker, icon and background in the app is hand-drawn by me. The development was AI-assisted.

## Features ✨

- **A scrapbook wall:** places, links, photos, notes and events as paper cards with washi tape and stickers, each with up to three photos (limited number of photos on purpose, choose the special ones!). Got a whole camera roll from a trip? Pick up to 20 photos at once and each becomes its own polaroid.
- **Decorate it your way:** pick the tape and sticker of each item, or let the app choose for you, from the tapes and stickers you allow for each type.
- **Arrange your wall:** long-press a card and move it to change its place; your friend sees your arrangement too.
- **Folders:** group items by trip, project or anything you like (e.g. "Porto"), as binder tabs above your wall. Give each folder a washi tape and a color, choose which folders appear as tabs and in what order, and fold the tabs away when you don't need them. Inside a folder, keep sub-folders (e.g. "Restaurants" or "Sky" in Porto), shown as little stacks of polaroids (pick each stack's cover, or "Show all" to see everything in the folder at once). Your friend sees your folders too.
- **Easy to browse:** filter by type, fold sections in the "All" view (it opens neatly folded), and see your events on a calendar, with a list of the month's events.
- **Handy details:** see which folder an item belongs to, open places in your maps app, share any item with friends who don't have KifKif, change an item's type (a photo can become a place).
- **Pair once, face to face:** one phone shows a QR code, the other scans it.
- **Sync on your Wi-Fi:** when both phones are on the same network, your collections update, end-to-end encrypted. Your friend's scrapbook appears read-only in its own tab, with a little dot on anything new.
- **Sync from afar:** not on the same Wi-Fi? Send your collection as an encrypted file through any messenger; only your paired friend can open it.
- **Automatic sync at home (optional):** collections stay up to date in the background, with a discreet notification when your friend adds something.
- **Save from any app:** share a Google Maps place, a web page, a photo or some text to KifKif; it recognises the type and fills in the details for you, or adds it to an item you already have (a book title to your "Books to read" note, a website to a place).
- **Backup:** save your whole scrapbook (items, photos, folders and your look) in one file, and restore it later or on a new phone.
- **Make it yours:** choose among hand-drawn backgrounds and fonts, set your name, and put your own photo and caption on your pairing polaroid.
- **On your own too:** without pairing, KifKif is simply a personal scrapbook.
## Privacy 🛰

KifKif is private by design:

- **No account, no server, no tracking.** The app never contacts the internet, and contains no analytics, ads or Google Play Services.
- **Your data stays on your phones.** Entries and photos are stored in the app's private storage; system backups are disabled.
- **Face-to-face pairing.** The QR code holds a random secret key, stored protected by the Android Keystore. Screenshots are blocked while the code is on screen.
- **Encrypted sync.** Collections are encrypted with AES-256-GCM using keys derived from the pairing key. A phone only answers after verifying that the other side holds the key, so other devices on the network learn nothing more than "a KifKif phone is here".
- **Careful with what it receives.** Everything coming from the other phone or from other apps is checked (format, size, origin) before being saved.
- **Notifications stay discreet:** they show your friend's name and a number, never the content.
- **Sync files stay private.** A collection sent from afar is encrypted with your pairing key: the messenger or cloud it travels through can't read it, and an old file sent again is refused.
- **Backups are yours.** A backup is a single file saved wherever you choose. It contains your items, photos and settings, never the pairing key. It isn't password-protected, so keep it somewhere safe.
KifKif hasn't been independently audited. If you find a security issue, please report it by opening an issue.

### Permissions

| Permission | Why |
|---|---|
| Camera | Scanning a pairing QR code (only while the scanner is open) |
| Internet, network state | Required by Android for any connection, including between two phones on the same Wi-Fi |
| Wi-Fi multicast | Finding the paired phone on the local network |
| Foreground service, start at boot | Optional automatic sync at home |
| Notifications | Optional "new items" notifications |

No location, contacts, Bluetooth or storage permissions.

## Install

**Requirements:** Android 8.0 or newer.

1. On your phone, tap **Download KifKif** above.
2. Your browser may warn that the file could be harmful: tap **Download anyway**. That's normal for apps outside the Play Store.
3. Open the downloaded file. If Android asks, **allow installing apps** from your browser, then come back.
4. Tap **Install**. If a "Play Protect" message appears, tap **Install anyway**.
5. Open KifKif ♥

To pair with your friend, open **Connect** on both phones: one shows a code, the other scans it.

**Good to know:** automatic sync works when both phones are on the same Wi-Fi. Some networks (public, guest or school Wi-Fi) don't let devices see each other. 
On some phones you might need to allow KifKif to run in the background in the battery settings for automatic sync to work reliably.

## Build from source

1. Install [Android Studio](https://developer.android.com/studio) (current stable) with JDK 17.
2. Clone this repository and open it as an existing project.
3. Let Gradle sync, connect a phone (Android 8.0+), and run the `app` configuration.

Built with Kotlin and Jetpack Compose. Dependencies: AndroidX, ZXing (QR codes) and Reorderable (arranging cards).

## Roadmap

- Pair from afar, without meeting in person or showing QR codes via a video call.
- Event reminders, with the option to remind your friend too
- Voice notes
- Use your own photo as a background
- Faster sync for large collections
- Groups of friends
- Bluetooth sync for when you're together without shared Wi-Fi
- F-Droid release

Ideas and feedback are welcome: feel free to open an issue.

## Credits

- The chunked AES-GCM encryption follows the approach used by [Since Us](https://github.com/DerDieDasLian/sinceus); KifKif's implementation is its own.
- Arranging cards: [Reorderable](https://github.com/Calvin-LL/Reorderable) by Calvin Liang (Apache 2.0).
- QR codes: [ZXing](https://github.com/zxing/zxing) and [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) (Apache 2.0).
- Fonts: Abel, Patrick Hand, Goudy Bookletter 1911 and Sniglet (SIL Open Font License), Satisfy (Apache 2.0). Their licences are included in `app/src/main/assets/fonts/`.
- Illustrations: hand-drawn by the author (see License below).
- Notification icon: heart from [Material Icons](https://github.com/google/material-design-icons) (Apache 2.0).

## License

- **Code:** [GNU General Public License v3.0](LICENSE).
- **Illustrations** (tapes, stickers, icons, backgrounds and the app icon, in `app/src/main/res/drawable-nodpi/` and `app/src/main/res/mipmap-*/`): © KifKif-Scrapbook, licensed under [Creative Commons BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). You may share and adapt them for non-commercial purposes, with credit, under the same license.
- **Fonts:** under their own licenses, included in `app/src/main/assets/fonts/`.
