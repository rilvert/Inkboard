# Inkboard

Inkboard is a private Android whiteboard prototype for BOOX E Ink tablets. The dotted canvas pans in any direction and keeps drawings, objects, and the last viewport on the device.

## Use the board

- Draw with **Pen** or drag out a **Rectangle**, **Ellipse**, or **Line**. Tap the **stroke width** icon to change the width for new marks.
- On BOOX, use the stylus to draw and a finger to pan. Pinch with two fingers to zoom. **Hand** also lets you pan with the stylus.
- Add a text card with **Note**. Use **Select** to move objects and select notes for editing. **Eraser** removes whole objects.
- Tap the fit icon to bring all items into view. Use the arrows in the header to undo and redo edits in the current session.
- The app opens in English on first launch. Use the globe in the header to change the language. Inkboard remembers the choice. Hover over an icon with the stylus or touch and hold it to see its label.

The prototype has one board stored in app-private storage. Its scope is local drawing and arranging objects. On compatible BOOX firmware, freehand ink uses the low-latency pen path from Lernstift. The app uses Android stylus input if that path is unavailable and supports touch drawing when running in an Android emulator.

## Build

Use JDK 17, Android SDK Platform 34, and Build Tools 34.0.0. Set `ANDROID_SDK_ROOT` (or `ANDROID_HOME`) and run `./build.sh`. The local signing key is created in `.build/`. The script creates and verifies `Inkboard.apk`. Install it on a BOOX running Android 12 or newer.

The build downloads the same pinned BOOX SDK dependencies as Lernstift and verifies their SHA-256 hashes.

## Deutsch

Inkboard ist ein privater Android-Entwurf für BOOX-E‑Ink-Geräte. Die gepunktete Fläche lässt sich frei verschieben und zoomen. Das Board und der letzte Ausschnitt bleiben auf dem Gerät.

- Mit **Stift**, **Rechteck**, **Ellipse** oder **Linie** zeichnen. Über das Symbol für die Strichstärke die Stärke für neue Zeichnungen ändern.
- Auf dem BOOX zeichnet der Stift und ein Finger verschiebt den Ausschnitt. Mit zwei Fingern zoomen. Mit **Hand** lässt sich der Ausschnitt auch per Stift verschieben.
- Mit **Notiz** Textkarten anlegen. Über **Auswahl** lassen sich Elemente verschieben und Notizen bearbeiten. Der **Radierer** löscht ganze Elemente.
- Über das Einpassen-Symbol alle Elemente gleichzeitig anzeigen. Die Pfeile im Kopfbereich machen Schritte der aktuellen Sitzung rückgängig oder stellen sie wieder her.
- Beim ersten Start ist die Oberfläche Englisch. Über den Globus lässt sich die Sprache wechseln. Die Auswahl wird gespeichert. Den Stift über ein Symbol halten oder das Symbol lange drücken, um die Beschriftung zu sehen.

Für den lokalen Build JDK 17, Android SDK Platform 34 und Build Tools 34.0.0 verwenden. `ANDROID_SDK_ROOT` (oder `ANDROID_HOME`) setzen und `./build.sh` ausführen. Die erzeugte APK lässt sich ab Android 12 installieren.
