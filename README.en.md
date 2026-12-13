<p align="center">
  <img src="icons/torrframe-metallic-film-icon.png" width="256" height="128" alt="TorrFrame app icon">
</p>

<h1 align="center">TorrFrame</h1>

<p align="center">
  <strong>Movies, series, and torrents on Android TV, phones, and tablets</strong><br>
  Browse the catalog, find a torrent, and start watching in one app.
</p>

<p align="center">
  <a href="https://github.com/HolyMayhem/TorrFrame/releases/latest">Download APK</a>
  &nbsp;·&nbsp;
  <a href="#installation">Installation</a>
  &nbsp;·&nbsp;
  <a href="#phone-remote">Phone Remote</a>
  &nbsp;·&nbsp;
  <a href="README.md">Русский</a> · <strong>English</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square" alt="Android 8.0 or later">
  <img src="https://img.shields.io/badge/Architecture-ARM64_%7C_ARMv7-77B900?style=flat-square" alt="ARM64 and ARMv7">
  <img src="https://img.shields.io/badge/TorrServer-included-77B900?style=flat-square" alt="TorrServer included">
  <img src="https://img.shields.io/badge/Languages-EN_%7C_RU-4388CC?style=flat-square" alt="English and Russian">
</p>

---

[TorrFrame 2.1.8](https://github.com/HolyMayhem/TorrFrame/releases/tag/v2.1.8) brings TV and handheld support to one official APK. It also introduces unified torrent search, season grouping, and a Material 3 Expressive interface.

<p align="center">
  <img src="https://github.com/user-attachments/assets/714b52b6-41f2-4c7b-ae2a-40047dd5271c" width="860" alt="Illustration of the TorrFrame interface on a TV and a tablet">
</p>

**TorrServer MatriX.152 is built in.** TorrFrame starts it on demand and can recover the local server after an unexpected stop. You can also connect an existing TorrServer in Settings.

## Features

| | What you can do |
| --- | --- |
| **Movie and TV catalog** | Explore titles with posters, descriptions, ratings, genres, and similar films. |
| **Unified torrent search** | Search all enabled sources or choose one. Filter results by quality, audio language, and other criteria. |
| **Favorites and Watch later** | Save titles and optionally display these collections on the catalog home page. |
| **Library and series** | Browse seasons and episodes, see viewing progress, and resume from a saved position. |
| **Built-in player** | Switch audio tracks and subtitles, adjust playback speed, and recover the stream after a brief connection issue. Use the built-in Media3 (ExoPlayer) or LibVLC engine, or choose an installed external player. |
| **Phone Remote** | Search and filter torrents, manage the library, control playback, and change settings from a browser. |
| **Performance profiles** | Choose a preset or adjust cache, animations, preloading, and background activity separately. |

## Installation

**One APK for Android 8.0 and later on ARM64 and ARMv7.** The universal build supports phones, tablets, Android TV, Google TV, and compatible Android TV boxes. The handheld layout adapts to portrait and landscape windows. TV devices retain remote navigation.

1. Download `TorrFrame-<version>.apk` from the current release. [Download TorrFrame](https://github.com/HolyMayhem/TorrFrame/releases/latest).
2. Open the APK on your device. For a TV or box, transfer it over your local network or with a USB drive.
3. Install the app and open **TorrFrame** from your apps list.

> [!NOTE]
> If Android asks, allow the file manager to install apps from this source.

The official APK can update an official installation of TorrFrame 1.0 in place, keeping settings and the library. In 1.0, you can check for updates manually under **Settings → Updates**.

### In-app updates

Open **Settings → About → Updates** to check manually. When automatic checks are enabled, TorrFrame shows a notice and a header button as soon as it finds a new release on GitHub. You can read the release notes and download the APK in the app. Confirm installation on your device. TorrFrame shows what’s new after the update, and the built-in TorrServer is updated with the app.

PhoneRemote shows the available version, release notes, and download progress. You can request installation from the web remote and confirm it on the device running TorrFrame. Android 17 requires local network permission for PhoneRemote, the built-in TorrServer's LAN mode, and connections to local services. Grant it under the relevant TorrFrame settings category.

### Phone and tablet controls

Swipe through catalog rows, tap a card to open it, and touch and hold for its context menu. You can paste a magnet link in the library. Tap the video to show or hide playback controls. Drag the seek bar, double-tap either side to skip 10 seconds, or swipe vertically on the left for brightness and on the right for volume. The built-in player pauses and preserves its position when you leave the app or lock the screen.

## First launch

The setup wizard helps you choose a language and appearance, connect your phone, and select a TorrServer. You can skip it and start using the app immediately.

The defaults are **Russian**, **Phone Remote on**, and **navigation hints off**. You can change them later. To repeat setup, open **Settings → About → First-time setup**.

## Start watching

**Catalog → choose a title → Find torrents → choose a torrent → Watch.**

Torrents added to TorrServer appear in **Library**. Playback can begin once TorrServer has the metadata and starts buffering the selected file. If a torrent contains no video files, the app shows the file extensions it found. You can choose a different torrent yourself.

When TorrFrame recognizes the file structure, a series page offers **Seasons** and **Episodes** tabs with viewing progress. Episode cards can show a title, description, and still when metadata is available. The built-in player can resume the right episode and move to the next one when it can determine the order.

Use the heart on a title’s page for **Favorites**, or the clock for **Watch later**. You can hide these rows from the catalog home page under **Settings → Catalog and library**.

| Remote button | Action |
| --- | --- |
| **Directional buttons** | Move between items. |
| **OK** | Select or open an item. |
| **Back** | Return to the previous screen. |
| **Hold OK on a catalog poster** | Open the title’s action menu. |
| **Hold OK on the Catalog tab** | Return to the catalog home page. |

## Phone Remote

Type on your phone instead of entering each letter with the TV remote. Find films, paste magnet links, manage your library, and control the built-in player. **No phone app is required.**

1. Connect your phone and TV to the **same home network**.
2. Select the phone icon in the top bar, or go to **Settings → Phone control**.
3. Scan the QR code. You can also open the displayed address in your browser and enter the on-screen pairing code.

The phone interface has four tabs: **Search**, **Library**, **Remote**, and **Settings**. Your library, Favorites, and Watch later are shared with the TV. The phone interface language can be changed independently.

Playback controls work with TorrFrame’s built-in player. External player features depend on the app you choose.

## Catalog and search

**TMDB** is selected by default. Under **Settings → Catalog and library**, you can choose **CUB** or automatic mode, which tries CUB if loading from TMDB fails. You can also choose the poster language there.

Full title details and similar films use TMDB in every mode. Images have separate fallback addresses. Catalog and image availability depend on access to these services from your network.

In **Settings → Torrent search**, you can enable sources and connect Jackett, Prowlarr, or JacRed. TorrServer Search and Torznab use the selected server and depend on its API support and configured indexers.

On the search screen, you can choose sources, sort results, prioritize Russian-language releases, and filter by resolution, audio, or season. Filters work on results already loaded. TorrFrame shows technical details when the source provides them or the release title contains enough information.

Torrent availability and playback speed depend on the search sources, your connection, and the peers sharing the file.

## Design and settings

The Material 3 Expressive interface brings floating settings panels, redesigned cards and dialogs, visible focus for TV remotes, and short transitions between Catalog and Library. On phones and tablets, the layout adjusts to screen size and orientation.

Go to **Settings → Interface** for light, dark, and pure-black **AMOLED** themes, English and Russian, accent colors, interface size, animations, and optional sounds. The separate **Performance** section lets you tune the load on your device.

## Acknowledgements

TorrFrame is an independent app using [TorrServer](https://github.com/YouROK/TorrServer), data from [TMDB](https://www.themoviedb.org/), the public [CUB](https://tmdb.cub.best/) catalog, and work from [TorrentSearch](https://github.com/prajwalch/TorrentSearch).

Thank you to their authors and contributors. These projects and services are distributed under their own terms and licenses. Third-party licenses are available in **Settings → About**.

## Privacy

Usage statistics are off by default. Go to **Settings → Privacy** to preview the report, turn sharing on or off, or reset the analytics identifier. [Data collected and how analytics works](telemetry/README.md).
