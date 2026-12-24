# Studio Camera

Studio Camera überträgt Bild und Ton vom Android-Smartphone an OBS. Die App benötigt Android 9 oder höher. Das Smartphone stellt die Bedienseite und den Stream auf Port 8080 bereit.

**[Aktuelle APK herunterladen](https://github.com/LindezaGrey/studio-camera/releases/latest/download/Studio-Camera.apk)** · [Alle Releases](https://github.com/LindezaGrey/studio-camera/releases)

## Smartphone einrichten

1. Kopiere die APK auf das Smartphone. Öffne sie im Dateimanager und bestätige die Installation. Erlaube bei Bedarf die Installation aus dieser Quelle.
2. Verbinde Smartphone und OBS-Rechner mit demselben privaten Netzwerk. Lege das Smartphone für ein Querformatbild auf die Seite.
3. Öffne **Studio Camera**. Tippe auf **Stream starten**. Erlaube den Zugriff auf die Kamera und für Ton auf das Mikrofon.
4. Öffne die angezeigte HTTP-Adresse am Rechner in Chrome oder Edge. Gib die sechsstellige PIN ein. Für die Vorschau auf dem Smartphone tippe direkt auf die Adresse in der App. Die App verbindet den Browser auf dem Smartphone automatisch.
5. Tippe zum Beenden auf **Stream stoppen**. Damit schließt die App auch den Webserver.

Nach der PIN-Eingabe zeigt die Webseite den Akkustand des Smartphones neben „Live“ an. Ein Blitz zeigt den Ladevorgang an. Im Akkubetrieb wird die Anzeige ab 20 % goldgelb und ab 10 % rot.

Für den Start vom Homescreen halte eine freie Stelle gedrückt. Wähle **Widgets → Studio Camera**. Mit beiden Widgets kannst du den Stream starten und stoppen. Das große Widget zeigt zusätzlich die Adresse und öffnet die Vorschau.

## Lokal aufnehmen

1. Starte den Stream. Wähle in der App oder auf der Webseite **Lokal aufnehmen**.
2. Tippe auf **Nur Aufnahme stoppen**, um den Stream weiter zu verwenden. **Stream und Aufnahme stoppen** speichert die Aufnahme und beendet auch den Webserver.
3. Öffne bei laufendem Stream **Aufnahmen** auf der Webseite. Wähle **Herunterladen** und prüfe die Datei. Mit **Löschen** und einer Bestätigung entfernst du die Datei vom Smartphone.

Das Smartphone speichert Bild und Ton vor der Übertragung als MPEG-Transportstrom (`.ts`). Bei einem WLAN-Ausfall läuft die Aufnahme weiter. Bei knappem Speicherplatz beendet die App die Aufnahme automatisch.

Die Dateien bleiben nach dem Ausschalten im privaten Speicher der App. Nach dem nächsten Streamstart kannst du wieder darauf zugreifen. Sichere die Dateien vor der Deinstallation. Android löscht dabei die Aufnahmen. Wer sich mit der PIN verbindet, kann alle Aufnahmen herunterladen und löschen.

## OBS einrichten

1. Klicke auf der Webseite unter **OBS-Medienquelle** auf **Kopieren**.
2. Wähle in OBS unter **Quellen** die Taste **+** und dann **Medienquelle**.
3. Deaktiviere **Lokale Datei**. Füge die kopierte URL in **Eingabe** ein.
4. Gib unter **Eingabeformat** den Wert `mpegts` ein. Klicke auf **OK**.
5. Prüfe das Bild in der OBS-Vorschau und den Pegel im Audiomixer.

OBS empfängt H.264-Video und AAC-Ton mit 48 kHz in einem MPEG-Transportstrom. Der Lautsprecher in der Webvorschau steuert nur den Ton am Browser. Wähle unter **Quelle → Mikrofon** den Eintrag **Stumm**, um auch den Ton in OBS zu unterbrechen.

Unter Android 9 und 10 verwendet die App bei einem ungültigen Bildpuffer des Android-Encoders automatisch [JCodec](app/src/main/assets/jcodec-LICENSE.txt) für H.264. Die Softwarekodierung benötigt mehr Rechenleistung. Wähle bei niedriger Bildrate eine kleinere Auflösung.

Für einen schnelleren Start der Medienquelle verwende **2 MB Netzwerkpufferung**. Trage unter **FFmpeg-Optionen** `analyzeduration=100000 probesize=131072` ein. Die Werte verkürzen die Analyse beim Öffnen. Falls OBS eine Ton- oder Bildspur überspringt, leere das Feld. Bei stockendem WLAN reduziere die Bitrate und schließe die Webvorschau nach der Einrichtung.

Verwende ein vertrautes Netzwerk. HTTP überträgt Bild, Ton und Steuerdaten im Klartext. Jede Person mit der Stream-URL im Netzwerk kann Bild und Ton empfangen. Halte die URL privat. Die PIN wechselt bei jedem Start. Die Stream-URL bleibt bei gleicher IP-Adresse und Installation gültig. Eine feste DHCP-Zuordnung für das Smartphone hält die IP-Adresse konstant.

## Kamera einstellen

- **Quelle** enthält Kamera, Objektiv, Auflösung, Bildrate, Bitrate und Audioeingang.
- **Bild** enthält Drehung, Spiegelung, Zoom, Licht und Fokus. Die App berücksichtigt die Drehung der Kamera und die gewählte Drehung. Über der Vorschau steht die Ausgabegröße für OBS.
- **Belichtung** enthält die Automatik und die manuellen Einstellungen. Wähle **Manuell** für ISO und Verschlusszeit. 20 ms entsprechen 1/50 s. Lange Belichtungen reduzieren die Bildrate.
- **Farbe** enthält Weißabgleich, Verstärkung, Farbeffekte und Tonwertkurven.
- **Verarbeitung** enthält unter anderem Stabilisierung, Rauschfilter und Schärfung.

Die App fragt die Funktionen über Android Camera2 und die verfügbaren Audioeingänge über Android AudioManager ab. Die Auswahl hängt vom Smartphone, der Kamera und dem Videoformat ab. Android bestimmt die nutzbaren Mikrofonrouten. Die Anzeige unter der Vorschau enthält die von der Kamera gemeldeten Werte für ISO und Verschlusszeit.

Die App speichert die Einstellungen lokal. **Zurücksetzen** stellt die Kamerawerte wieder her und behält die Mikrofonwahl bei.

## Mikrofon einstellen

Unter **Mikrofon** wählst du den Audioeingang. Android 9 bestimmt die Mikrofonrichtung automatisch. Ab Android 10 kannst du unter **Mikrofonrichtung** einen Hinweis zur Tonverarbeitung geben. Die Wirkung hängt vom Gerät und vom gewählten Eingang ab.

- **Standard** überlässt die Tonaufnahme dem Smartphone.
- **Stimme vor dem Display** passt, wenn du beim Sprechen auf das Display schaust.
- **Stimme vor der Rückkamera** passt, wenn die Hauptkamera auf dich zeigt.
- **Externes Mikrofon** passt zum Beispiel für ein USB-Mikrofon. Wähle es zuerst unter **Mikrofon** aus.

## Bei Verbindungsproblemen

- Prüfe die IP-Adresse und den WLAN-Zugang. Gastnetze können den Zugriff zwischen Geräten sperren. Verwende ein Netz mit privater IPv4-Adresse.
- Prüfe bei stockendem Bild zuerst 1280 × 720, 30 fps und 4 Mbit/s. Eine geöffnete Webvorschau benötigt einen zusätzlichen Stream.
- Prüfe bei fehlendem Ton die Mikrofonberechtigung, den gewählten Eingang und den Audiomixer in OBS.

## Release auf GitHub erstellen

Der [Release-Workflow](.github/workflows/release.yml) startet beim Push eines neuen Tags. Verwende für jede Version einen neuen Tag. Beispiel für die erste Version

```sh
git tag -a v1.0.0 -m "Studio Camera 1.0.0"
git push origin v1.0.0
```

Falls der Build eines Tags fehlschlägt, kannst du nach einer Korrektur des Workflows auf `main` denselben Tag erneut bauen. Öffne [Android release](https://github.com/LindezaGrey/studio-camera/actions/workflows/release.yml) und wähle **Run workflow**. Wähle den Branch `main` und gib den vorhandenen Tag ein. GitHub verwendet den Workflow von `main` und den Quellcode des Tags.

GitHub Actions prüft den Code mit Android Lint und baut die APK. Ein separater Job signiert die APK und prüft das Zertifikat der ersten Version. GitHub veröffentlicht `Studio-Camera.apk` und `Studio-Camera.apk.sha256` im Release. Ein Tag wie `v1.1.0-rc.1` erstellt eine Vorabversion.

Aus `v1.0.0` wird der Android-Versionsname `1.0.0`. Der Versionscode entspricht der Nummer des Workflow-Laufs plus drei. Die lokal signierten Versionen 1.0 bis 1.0.2 verwenden die Codes 1 bis 3.

### Signatur einrichten

Hinterlege beim ersten Einrichten die beiden Actions Secrets im Repository. Verwende dazu die angemeldete GitHub CLI im Projektordner. Die folgenden Befehle lesen die Dateien auf dem Mac mit dem ursprünglichen Signaturschlüssel.

```sh
base64 < "$HOME/.android/studio-camera/release.jks" | tr -d '\n' | gh secret set STUDIO_KEYSTORE_BASE64
gh secret set STUDIO_PASSWORD < "$HOME/.android/studio-camera/password"
```

Bewahre den Schlüssel und das Passwort für spätere Updates geschützt auf. Beschränke das Erstellen von Release-Tags auf vertrauenswürdige Personen.

## APK lokal bauen

Verwende JDK 17, Android SDK 35 und die mitgelieferte Gradle-Version. Auf dem eingerichteten Mac setzt `source .tools/env` die lokalen Pfade.

```sh
./gradlew lintDebug assembleDebug
```

Verwende für ein lokales Update den ursprünglichen Schlüssel mit Alias `studio` und das zugehörige Passwort. Setze den Versionscode auf einen höheren Wert als den der installierten App.

```sh
export STUDIO_KEYSTORE="$HOME/.android/studio-camera/release.jks"
export STUDIO_PASSWORD="$(cat "$HOME/.android/studio-camera/password")"
./gradlew assembleRelease -PstudioVersionName=1.0.3 -PstudioVersionCode=4
cp app/build/outputs/apk/release/app-release.apk Studio-Camera.apk
unset STUDIO_PASSWORD
```

## Weboberfläche

Die Gestaltung orientiert sich an [Nagler & Boscher](https://nagler-boscher.de/). Die App liefert [Manrope](app/src/main/assets/manrope-LICENSE.txt) und [mpegts.js 1.8.2](app/src/main/assets/mpegts-LICENSE.txt) lokal aus. Weitere Lizenzangaben stehen in [mpegts.js.LICENSE.txt](app/src/main/assets/mpegts.js.LICENSE.txt).
