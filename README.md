# Drive Cloud

**Turn the drive you already own into your own cloud.**

Phone storage full? Paying every month for cloud space? Drive Cloud lets your phone use the external drive on your computer as if it were cloud storage. Browse it, back up to it and search it from anywhere. There is no subscription, and your files stay on your own drive.

<p align="center"><img src="docs/trailer.webp" alt="Drive Cloud trailer" width="100%"></p>

⬇ **[Download Drive Cloud 3.0](../../releases/tag/v3.0)** · [Website](https://senalgunarathna-lgtm.github.io/drivecloud-app/) · [Full-quality trailer (MP4)](../../releases/download/v3.0/DriveCloud-trailer.mp4)

## What you can do

| | |
|---|---|
| **Reach your files anywhere** | Your phone connects to your computer privately through [Tailscale](https://tailscale.com). |
| **Back up automatically** | New photos and videos copy themselves to the drive. |
| **Find photos by what is in them** | Search "dog" or "beach". Photos are sorted on your own computer, with no AI service. |
| **Watch and read** | Open videos and PDFs without downloading them first. |
| **Share with a friend** | Read-only access to one drive or folder, which you can remove at any time. |
| **Watch passes** | A friend anywhere watches a drive or folder for a set time, with a QR code. No Tailscale needed on their side. |
| **Albums and favorites** | Kept on the drive, so every phone sees them. |
| **Encrypted Safe** | Files are encrypted on the phone with your password before they reach the drive. |
| **Clean up** | Finds duplicate files and frees the space. |
| **Home screen widget** | Drive space and last backup at a glance. |
| **Creator mode** | Camera details, sorting by date, and client picks during a review. |
| **Free up your phone** | Remove backed-up photos and videos, only after the drive shows the same file. |
| **Stay up to date** | The apps tell you when a new version is on GitHub. |
| **See your storage** | What is taking up space, and the biggest files. |
| **Stay safe** | Pairing codes, a trash for deleted files, activity history and app lock. |
| **Make it yours** | Accent colors, light and dark themes, animation and haptic settings. |

## Screens

| Files | Search | Smart | Backup |
|---|---|---|---|
| <img src="docs/screenshots/phone-files.png" width="200"> | <img src="docs/screenshots/phone-search.png" width="200"> | <img src="docs/screenshots/phone-smart.png" width="200"> | <img src="docs/screenshots/phone-backup.png" width="200"> |

| Storage | Uploads | Themes | Light |
|---|---|---|---|
| <img src="docs/screenshots/phone-storage.png" width="200"> | <img src="docs/screenshots/phone-uploads.png" width="200"> | <img src="docs/screenshots/phone-settings.png" width="200"> | <img src="docs/screenshots/phone-light-theme.png" width="200"> |

On the computer (Mac shown):

<img src="docs/screenshots/mac-share.jpg" width="420"> <img src="docs/screenshots/mac-phones.jpg" width="420">

## Get started

1. **Install Tailscale** on the computer and the phone, and sign in to the same account on both.
2. **On the computer**, run Drive Cloud ([Windows exe or Mac DMG](../../releases/tag/v3.0)), tick the drive to share and press **Pair my phone**.
3. **On the phone**, install `DriveCloud.apk`, tap **Scan QR code** and you are connected.

The computer has to be on and awake, with the drive plugged in, for the phone to reach it.

### Watch passes

On the computer, open **Phones**, press **Watch pass**, choose a drive or folder and a time. The first time, it asks to download Cloudflare's free `cloudflared` program. Your friend opens **Connect a PC** in the app and scans the code.

While a pass is open, the computer can be reached through a temporary public address. That address only lets a guest list and watch what you chose, and it closes when the time is up. Films play at full quality if both internet connections are fast enough (4K needs roughly 25 to 80 Mbit/s).

### Privacy

To count users, the apps send a random number, the platform and the country to the project's Firebase database. You can switch this off in the app.

### Requirements

- Android 10 or newer
- Windows 10 or 11, or macOS 13 or newer (the DMG is for Apple silicon)
- Tailscale on every device
- Searching photos by content needs the model files. The Mac build includes them; on Windows they go in a `models` folder beside the program.

## Building from source

| Part | Folder | How |
|---|---|---|
| Android app | `app/` | Add your own Firebase `app/google-services.json`, then `gradlew :app:assembleRelease` |
| Windows app | `windows-app/` | `build.bat` |
| Mac app | `mac-app/` | `bash build_mac.sh` on a Mac |

Server tests: `python windows-app/test_server.py`

### Live user count and short codes (for the project owner)

1. In the [Firebase console](https://console.firebase.google.com), open **Realtime Database** and create a database.
2. Paste `firebase-rules.json` into its **Rules** tab and publish.
3. Put the database address in `docs/config.json` and push. The apps and the website pick it up without an update.

## Credits

Made by [Aveesha Senevirathne](https://github.com/aveeshasenevirathne2-hub) and [Senal Gunarathna](https://github.com/senalgunarathna-lgtm) with Claude.
