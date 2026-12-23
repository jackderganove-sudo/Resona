# Resona Desktop (Linux und macOS) – Installation

Resona Desktop gibt es auf GitHub unter **Releases** (Tag `desktop-v…`, zusätzlich auch
am jeweils neuesten Android-Release). Die Linux-Pakete sind für x86_64, die Mac-App gibt es für
Apple-Chips und für Intel. Alle bringen ihr eigenes Java mit.

## macOS

Ab macOS 12. mpv, yt-dlp, ffmpeg und whisper.cpp stecken schon in der App.

1. Die passende Datei laden: `Resona-<version>-macos-arm64.dmg` (Apple-Chip, M1 und neuer) oder
   `Resona-<version>-macos-x86_64.dmg` (Intel). Welcher Chip: Apfel-Menü › „Über diesen Mac“.
2. Die .dmg öffnen und Resona in „Programme“ ziehen.
3. Die App ist nicht bei Apple angemeldet (das kostet jährlich Geld), deshalb blockiert macOS den
   ersten Start. Einmal im Terminal freigeben, danach startet sie normal:
   ```sh
   xattr -dr com.apple.quarantine /Applications/Resona.app
   ```
   Nach jedem Update ist das wieder nötig.

- Medientasten und das Kontrollzentrum steuern Resona. ⌘ ersetzt bei den Tastenkürzeln Strg.
- Daten: `~/Library/Application Support/Resona/`, Downloads: `~/Musik/Resona/`.
- Lädt YouTube nicht mehr, hilft meist eine neuere Resona-Version. Schneller geht es mit einem
  eigenen `yt-dlp` in `~/Library/Application Support/Resona/tools/`, das hat Vorrang.
- Enthalten sind libmpv aus [IINA](https://github.com/iina/iina) (GPLv3),
  [yt-dlp](https://github.com/yt-dlp/yt-dlp), [deno](https://github.com/denoland/deno),
  [FFmpeg](https://ffmpeg.org) (LGPL) und [whisper.cpp](https://github.com/ggml-org/whisper.cpp).
- Selbst bauen (auf einem Mac): Schritte im Job `mac` von `.github/workflows/desktop.yml`.

## Voraussetzungen (Linux)

- **mpv** (libmpv) und **yt-dlp** – ohne sie spielt nichts.
- optional: `pipewire-pulse` (Lautsprecher-Auswahl), `ffmpeg` + `whisper.cpp` (KI-Sync),
  `playerctl` (Medientasten testen).

## CachyOS / Arch

Variante A – fertiges Paket aus dem Release:

```sh
sudo pacman -S --needed mpv yt-dlp
sudo pacman -U resona-desktop-bin-<version>-1-x86_64.pkg.tar.zst
```

Variante B – selbst bauen mit dem `PKGBUILD` aus dem Release:

```sh
mkdir resona && cd resona && cp ~/Downloads/PKGBUILD .
makepkg -si
```

Deinstallieren: `sudo pacman -R resona-desktop-bin`.

## AppImage (jede Distribution)

```sh
chmod +x Resona-<version>-x86_64.AppImage
./Resona-<version>-x86_64.AppImage
```

Ohne FUSE: `APPIMAGE_EXTRACT_AND_RUN=1 ./Resona-…AppImage`.

## Andere Pakete

- Debian/Ubuntu: `sudo apt install ./resona-desktop-<version>-amd64.deb`
- Fedora: `sudo dnf install ./resona-desktop-<version>-x86_64.rpm`
- Archiv: `tar xzf resona-desktop-<version>-linux-x86_64.tar.gz && resona/bin/resona`

## Hyprland

- Resona läuft über XWayland (Compose Desktop hat noch kein natives Wayland). Für scharfe
  Schrift bei Skalierung > 1 in `hyprland.conf`:
  `xwayland { force_zero_scaling = true }` – Resona übernimmt dann die Monitor-Skalierung
  selbst. Alternativ in Resona: Einstellungen › „Skalierung (HiDPI)“.
  Bruchteile wie 1,5 gehen: Java skaliert nur ganzzahlig, den Rest rechnet Resona selbst.
- Glas-Look: Einstellungen › „Glas-Look (transparentes Fenster)“ einschalten. Hyprland
  blurt transparente Fenster ohne eigene Regel; nur wenn Blur bei dir abgeschaltet ist oder
  du Resona gezielt ansprechen willst, brauchst du eine Fensterregel für die Fensterklasse
  `resona` (bei neueren Hyprland-Versionen wie 0.57 in der Lua-Konfiguration statt `windowrule = …`; die genaue
  Schreibweise steht im Hyprland-Wiki unter „Window Rules“). Prüfen mit `hyprctl clients`.
- Mini-Lyrics (Strg+M) und Mini-Player öffnen als schwebende Dialogfenster, Hyprland kachelt
  sie nicht.
- Caelestia/Matugen-Farben: Einstellungen › „Farben von Caelestia/Matugen“. Gelesen werden
  `~/.local/state/caelestia/scheme.json`, `~/.cache/matugen/colors.json` oder eine eigene
  `~/.config/resona/colors.json`.

Screenshots unter Hyprland: [Caelestia-Farben](screens-desktop/desktop-02-caelestia-farben-an.png), [Glas-Look](screens-desktop/desktop-03-glas-look-blur.png), [Heimnetz-Sync](screens-desktop/desktop-05-sync-gekoppelt-protokoll.png).

## Tastenkürzel

Leertaste Play/Pause · ←/→ 5 s spulen · Strg+←/→ voriger/nächster Song · ↑/↓ Lautstärke ·
Strg+F Suche · Strg+L Lyrics · Strg+D zum Drop · Strg+M Mini-Lyrics · Esc zurück ·
Medientasten über MPRIS.

## Dateien (Linux)

- Einstellungen: `~/.config/resona/`
- Datenbank, eigene Lyrics, KI-Modelle: `~/.local/share/resona/`
- Downloads: `~/Music/Resona/` (bzw. der XDG-Musikordner)

## Updates

Resona prüft beim Start die GitHub-Releases und zeigt einen Hinweis, wenn es eine neuere
Desktop-Version gibt. Es wird nie automatisch installiert; der Hinweis lässt sich wegklicken
und in den Einstellungen abschalten.
