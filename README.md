# Modal IME Switcher

Modal IME Switcher is an IntelliJ Platform plugin that switches your OS IME when IdeaVim changes modes.

## Features

- Normal mode: switch IME to a fixed input source (default: `com.apple.keylayout.UnicodeHexInput`).
- Insert mode: restore the previously active IME.
- Focus handling: re-apply IME on editor focus and capture on blur.

## Requirements

- IntelliJ Platform IDEs 2024.2+ (IDEA, PyCharm, RustRover, etc.)
- IdeaVim plugin installed and enabled
- An IME switching CLI installed and available on PATH (macOS/Linux)

## Configuration

Settings: `Preferences | Tools | Modal IME Switcher`

Defaults:

- `command`: `im-select`
- `normal mode args`: `com.apple.keylayout.UnicodeHexInput`

The plugin calls:

- `im-select` with no arguments to read the current IME
- `im-select <normal mode args>` when entering Normal mode
- `im-select <captured ime>` when entering Insert mode

## Presets

The settings UI includes presets that overwrite `command` and `normal mode args`.

Common examples:

- macOS (im-select)
  - `command`: `im-select`
  - `normal mode args`: `com.apple.keylayout.ABC`
  - `normal mode args`: `com.apple.keylayout.UnicodeHexInput`
- Linux (fcitx5)
  - `command`: `fcitx5-remote`
  - `normal mode args`: `-s keyboard-us`
- Linux (ibus)
  - `command`: `ibus`
  - `normal mode args`: `engine xkb:us::eng`

## Build

Requires JDK 21 for building.

```bash
./gradlew build
```

The plugin ZIP will be created at:

- `build/distributions/modal-ime-switcher-0.1.0.zip`

If the default download fails on macOS (DMG extraction), use a local IDE instead (2024.2+):

```bash
./gradlew build -PlocalIdePath="/Applications/IntelliJ IDEA.app"
```

## Install (Manual)

1. Build the plugin ZIP.
2. Open your IDE.
3. Go to `Preferences | Plugins`.
4. Click the gear icon and choose `Install Plugin from Disk...`.
5. Select `build/distributions/modal-ime-switcher-0.1.0.zip`.
6. Restart the IDE when prompted.

## License

MIT. See `LICENSE.md`.
