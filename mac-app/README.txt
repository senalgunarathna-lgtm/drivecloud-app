Drive Cloud for Mac
===================

What you need on the Mac
  - macOS 13 or newer. Real Liquid Glass needs macOS 26 (Tahoe) or newer;
    older versions get a frosted glass look instead.
  - Tailscale, signed in to the same account as your phone.
  - Apple's Command Line Tools (run: xcode-select --install).

Build it (once)
  1. Unzip this folder on the Mac.
  2. Open Terminal, type "cd " (with a space), drag the mac-app folder onto
     the window and press Return.
  3. Run:  bash build_mac.sh
     It installs the Python packages, downloads the photo model (about 400 MB
     from huggingface.co) and makes a DMG in the dist folder.
  4. Open the DMG, drag "Drive Cloud" into Applications and open it.

Using the DMG on another Mac
  - It needs no Python or build tools there, only Tailscale.
  - It runs on the same kind of chip as the Mac that built it (Apple silicon
    or Intel).
  - It is not notarized by Apple, so macOS blocks it the first time. Open
    System Settings, Privacy & Security, and press "Open Anyway".

First run
  - If macOS asks to let Drive Cloud (or Python) accept incoming connections
    or read removable volumes, choose Allow.
  - Plug in your drive, tick it, then press "Pair my phone" and scan the code
    with the phone app.

Good to know
  - Closing the window keeps sharing. Quit from the menu bar icon.
  - Once it is in Applications, it opens by itself when you log in. You can
    turn that off in the window or the menu bar.
  - Phones cannot connect while the Mac is asleep.
  - Settings are in ~/Library/Application Support/DriveCloud.
