# F-Droid-Quelle

Eigene Quelle für die F-Droid-App mit den stabilen Android-Versionen von Resona:
`https://jackderganove-sudo.github.io/Resona/fdroid/repo`

Nach jedem Release baut `.github/workflows/fdroid.yml` sie neu und stellt sie über GitHub Pages
online. Von Hand: Actions → „F-Droid-Quelle“ → Run workflow.

- `build.sh` lädt die APKs der letzten drei stabilen Versionen und signiert den Index
- `config.yml`: Name, Adresse und Beschreibung der Quelle
- `app.yml`, `metadata/`: was F-Droid über Resona anzeigt

## Warum so

- **GitHub Pages statt Releases:** Die F-Droid-App folgt keinen Weiterleitungen, und
  Release-Downloads sind welche.
- **Kein APK in Git:** Pages bekommt die Dateien direkt aus dem Workflow. Pages erlaubt 1 GB, deshalb
  nur drei Versionen, und etwa 100 GB Übertragung im Monat, also rund 1000 Downloads.
- **Nur arm64:** Die universelle APK (259 MB) hat denselben Versionscode, F-Droid könnte also die
  falsche wählen.

## Schlüssel

Fingerabdruck (SHA-256): `3C00C0E8E750C75DAEC411884B1DD78801365CBD694DCF368588EC59278B6037`

Der Index ist mit einem eigenen Schlüssel signiert, nicht mit dem der App. Er liegt als Secret in
diesem Repo: `FDROID_KEYSTORE_BASE64` (PKCS12, Alias `resona-fdroid`) und `FDROID_KEYSTORE_PASS`.
Geht er verloren, müssen alle Nutzer die Quelle neu hinzufügen. Secrets lassen sich nicht wieder
auslesen, darum braucht es eine Sicherung außerhalb von GitHub.
