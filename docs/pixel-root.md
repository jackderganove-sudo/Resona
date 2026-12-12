# Pixel als Testgerät (gerootet) – Einrichtung und Werkzeuge

Stand 08.12.2026. Pixel 11 Pro, Android 17 stable, Root mit **Magisk 31.1**.
Resona (und alle anderen Apps) setzen **nie** Root voraus – Root ist nur ein
Entwicklungswerkzeug. Was Resona auf normalen Handys können muss, wird weiter ohne
Root getestet.

Die Werkzeuge liegen im Claude-Skill `pixel-adb` (`~/.claude/skills/pixel-adb/`):
`connect.sh` (Verbindung), `awake.sh` (Bildschirm an), `root.sh` (Root-Werkzeuge),
`root/adb-home-tcp/` (Magisk-Modul für den festen Port).

## 1. Verbindung

`connect.sh` probiert der Reihe nach:

1. **192.168.178.85:5555** – fester Port, nur im Heim-WLAN (Magisk-Modul unten).
2. **Kabelloses Debugging** über mDNS (Port wechselt bei jedem Einschalten).
3. Sonst Meldung: neu koppeln („Gerät mit Kopplungscode koppeln“ → Code an Claude,
   der führt `adb pair <IP:Port> <Code>` aus).

Antwortet 5555 nicht, das Pixel ist aber per kabellosem Debugging erreichbar, ist nach
einem **Systemupdate Root weg** → `init_boot` mit Magisk neu patchen. Das Modul liegt
in `/data` und läuft danach wieder.

### Magisk-Modul `adb-home-tcp`

- Prüft alle 20 s die SSID. Beginnt sie mit `FRITZ!Box 5590 FM` (2,4 und 5 GHz):
  `service.adb.tcp.port=5555`, sonst `-1` → adb ist außerhalb des Heim-WLANs nicht
  über das Netz erreichbar. adbd startet nur neu, wenn sich der Port ändert.
- adb verlangt auch auf 5555 einen autorisierten Schlüssel (der gekoppelte PC ist es).
- Abschalten: in Magisk das Modul „adb TCP 5555 (nur Heim-WLAN)“ deaktivieren.
- Log: `/data/adb/modules/adb-home-tcp/state.log`.

### Feste IP in der FRITZ!Box

1. `http://fritz.box` öffnen und anmelden.
2. **Heimnetz → Netzwerk → Netzwerkverbindungen**, beim Pixel auf den Stift
   („Bearbeiten“) tippen.
3. Haken bei **„Diesem Netzwerkgerät immer die gleiche IPv4-Adresse zuweisen“**,
   Adresse `192.168.178.85`, **OK**.
4. Am Pixel: Einstellungen → Netzwerk & Internet → Internet → Zahnrad beim
   FRITZ!Box-WLAN → **Datenschutz**. Die Standardeinstellung „Zufällige MAC-Adresse
   verwenden“ bleibt pro WLAN gleich und reicht. „Geräte-MAC verwenden“ wäre noch
   sicherer, weil Android die zufällige MAC sonst bei „WLAN entfernen/neu verbinden“
   neu würfelt und die Reservierung dann nicht mehr greift.
5. Prüfen: WLAN aus/an, dann `adb connect 192.168.178.85:5555`.

## 2. Root-Werkzeuge (`root.sh`)

| Befehl | Zweck |
|---|---|
| `check` | Root da? Exit 3 = nein (Magisk neu patchen bzw. in Magisk „Superuser → Shell“ erlauben) |
| `backup <paket\|adb> [label]` | App-Daten (`/data/data`, `/data/user_de`, `Android/data`, ohne Cache) bzw. `/data/adb` → `~/Backups/pixel/<paket>/` auf dem PC |
| `restore <paket> <datei>` | sichert zuerst den aktuellen Stand (`…-pre-restore.tgz`), stellt dann wieder her (Besitzer, SELinux-Kontext) |
| `ls`, `prefs`, `sql` | App-Daten lesen: Verzeichnis, SharedPreferences (Geheimnis-artige Werte maskiert), SQLite-Abfrage auf einer Kopie |
| `cpu-lock [%]`, `cpu-unlock`, `cpu-status` | alle CPU-Cluster auf eine feste Frequenz (Standard 60 % vom Maximum) für vergleichbare Messungen |
| `trace <s> <datei> [paket]` | ausführlicher Perfetto-Trace (Scheduler, Frequenzen, Idle, gfx/view/input/audio, Frame-Timeline) |
| `net-block <paket> <host…>` | TLS-Verbindungen der App zu diesen Hosts abweisen (SNI) und QUIC sperren – Ausweich-Wege testen |
| `net-slow <paket> <KB/s> [verlust%]` | Downloads der App drosseln, optional Paketverlust; adb bleibt schnell |
| `net-reset`, `net-status` | alle Netzregeln weg / anzeigen |
| `doze on\|off`, `saver on\|off` | Deep-Doze bzw. Stromsparmodus erzwingen (Akku virtuell abgesteckt) und zurück |
| `mitm-ca add <pem>\|remove\|status` | mitmproxy-CA nur im Speicher als System-CA (auch in der Conscrypt-APEX), weg nach `remove` oder Neustart |
| `reset-all` | CPU, Netz, Doze, Stromsparen, CA zurücksetzen |

Regeln:

- **Vor jedem riskanten Test ein Backup, danach wiederherstellen** – Emils Daten gehen
  nie verloren. Vor Systemänderungen `backup adb`.
- Nichts an System-Partitionen, das sich nicht rückgängig machen lässt. Alles
  Temporäre wird nach dem Test zurückgesetzt (`reset-all`).
- Mitschnitte (mitmproxy) und App-Daten-Auszüge mit Tokens/Cookies werden nie
  committet und nicht in den Chat kopiert; Lyrics aus App-Daten nur als Anzahl/Hash.
- Geprüft am 08.12.: Backup (am 12.12. erneut, 279 MB über WLAN in ~16 min; Restore noch
  nicht am Gerät ausprobiert), CPU-Festlegung und Rücksetzen, Netzregeln
  (iptables/ip6tables mit owner/string/hashlimit/connmark) setzen und entfernen,
  Doze/Stromsparen an/aus, Wegwerf-CA einhängen und wieder aushängen, Perfetto-Trace.

## 3. Weitere Root-Nutzung

- **Shizuku** startet per Root beim Booten (Startmethode Root); ShizuBox läuft darüber
  wie bisher (Prozessliste, Tweaks, CPU, Geräteinfo geprüft). Eine eigene Funktion
  „kabelloses Debugging automatisch“ hat ShizuBox nicht – das übernimmt jetzt das
  Magisk-Modul.
- Weitere Magisk-Module auf dem Gerät (nicht anfassen): Iconify, PixelXpert-Next,
  Systemless Hosts, Play Integrity Fix, Tricky Store, Vector.
