# Guild Agents — Command your coding agents from Android.

Guild Agents is an RPG-themed Android client for working with OMP coding agents on your Mac. The Mac runs the agents and their tmux sessions; Android provides the guild roster and an interactive terminal over SSH.

## Screenshots

| Guild roster | Agent Wardrobe | Agent console (demo) |
| --- | --- | --- |
| <img src="screenshots/guild.png" width="250" alt="Guild roster with the Command Deck and Add agent card"> | <img src="screenshots/wardrobe.png" width="250" alt="Agent Wardrobe with a chibi portrait and equipment controls"> | <img src="screenshots/console.png" width="250" alt="Agent console connected over SSH in a demo session"> |

## Features

- Open or resume agent terminals from the collapsible **Guild** roster.
- Manage up to ten agents, choose a workspace under `~/Documents`, and select an OMP model by provider.
- Customize agent portraits in **Wardrobe**, save up to five quick actions per agent, and organize work on the task board. Quick actions submit their saved text to the agent immediately.

## Build and install

Open the project in Android Studio with Android SDK 37 installed. The app supports Android 8.0 (API 26) and newer. To build and run the JVM checks from the command line:

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Use the same signing key to install over an existing build. Do not uninstall an existing installation unless you intend to remove its local data.

## Connect to a Mac

1. Enable **Remote Login** in macOS System Settings. Use a trusted network or VPN; do not expose SSH directly to the public internet.
2. Install OMP, configure its model providers, and make sure `omp models --json` works on the Mac. Install tmux at `/opt/homebrew/bin/tmux` and ensure `/usr/bin/python3` is available.
3. In **Settings → SSH Settings**, enter the Mac hostname, SSH username, port, and trusted Ed25519 host fingerprint. Get the fingerprint on the Mac with `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`. Authorize the app's public key in that account's `~/.ssh/authorized_keys`. Never share the private key.
4. Open **Guild**. If the orchestration agent directory does not exist, the app seeds one agent under `~/Documents/omp-orchestration`. Use the agent card's gear to select a workspace and a model available on your Mac. Launch changes apply the next time the agent starts.

The separate orchestration panel is not included. If installed at `~/Documents/omp-orchestration/panel/server.py`, its `--mobile-status` command provides additional agent status details. The Android app does not create or update that panel.

## Optional local updates

Run `bash publish-local-update.sh` on the Mac with `jq`, `zip`, and `unzip` installed. It builds the debug APK and publishes it with a SHA-256 manifest to `~/Documents/guild-agents-updates`. The app's **Check for updates** action reads that manifest over SSH. Increment `versionCode` before publishing another update.

Bundled xterm.js notices are in `app/src/main/assets/`.
