# Inkboard

Inkboard is a private Android whiteboard prototype for BOOX E Ink tablets. The dotted canvas pans in any direction and keeps drawings, objects, and the last viewport on the device.

## Manage projects

Open the folder in the board header to see saved projects. Tap **+** to create one, a project name to open it, or the pencil to rename it. Inkboard saves changes automatically. The disk icon saves immediately and confirms success. Each project stores its own board and viewport on the device. A board saved with an earlier version appears as **My Board** on upgrade.

## Use the board

- Draw with **Pen** or drag out a **Rectangle**, **Ellipse**, or **Line**. Tap the **stroke width** icon to change the width for new marks.
- On BOOX, use the stylus to draw and a finger to pan. Pinch with two fingers to zoom. **Hand** also lets you pan with the stylus.
- Draw flowcharts with rectangles, ellipses, and decision diamonds. Select a shape and hover over a side port for a preview. Tap it to connect to a nearby object or add a new step. Drag the port to choose the target yourself. Line and Arrow also connect shapes, notes, and Markdown cards.
- In **Select**, hold a shape to copy it or switch its shape type. Hold a blank spot to paste a copy there. Double-tap a shape to edit its text on the board.
- Open **Selection tools** next to **Select** to toggle individual objects, drag an outline, or draw a lasso. Start an area selection outside the current selection. Drag any selected member to move all selected items.
- Use **Selection actions** in the header to group, ungroup, or delete the selection. Groups are stored on the board. Deletion also removes connections attached to deleted nodes. Undo restores the entire change.
- In **Selection actions**, copy or duplicate selected items. Hold a blank spot to paste. Copies keep groups and internal connections, with fresh identities and unlocked positions. Align edges or centers, or distribute at least three objects or groups with equal gaps. Lock the positions of selected items to protect them from drags and alignment.
- Select a connection to drag either endpoint, move its square route handle, or change its style. Drag onto the body for an automatic attachment or onto a side port for a fixed attachment. Double-tap a route handle to reset it.
- The connection settings offer straight, right-angle, and curved routes, arrowheads at either end, width, dashes, and line jumps for straight and right-angle routes. Use the edit icon to add labels, then drag them along the line. When there is room, the insert icon adds a shape in the middle and keeps both sides connected.
- Use the import icon to add Markdown files, or drop them onto the board when the Android file manager supports drag and drop. A card shows the filename and the beginning of its formatted preview. Tap the card in **Select** mode to open it.
- The reader has source-only, split, and preview-only modes. Click a source line or a rendered element to highlight its match. Markdown and fenced Mermaid blocks render offline. Each imported file is stored as a local copy, up to 1 MB. A file's mode is remembered.
- Add a text card with **Note**. Use **Select** to move objects and select notes for editing. **Eraser** removes whole objects.
- The minimap marks the current viewport. Tap or drag within it to move around the board. Toggle it with the minimap icon.
- Tap the fit icon to bring all items into view. Use the arrows in the header to undo and redo edits in the current session.
- The app opens in English on first launch. Use the globe in the project overview to change the language. Inkboard remembers the choice. Hover over an icon with the stylus or touch and hold it to see its label.

Projects use app-private storage. On compatible BOOX firmware, freehand ink uses the low-latency pen path from Lernstift. The app uses Android stylus input if that path is unavailable and supports touch drawing when running in an Android emulator.

## Build

Use JDK 17, Node.js with npm, Android SDK Platform 34, and Build Tools 34.0.0. Set `ANDROID_SDK_ROOT` (or `ANDROID_HOME`) and run `./build.sh`. The local signing key is created in `.build/`. The script creates and verifies `Inkboard.apk`. Install it on a BOOX running Android 12 or newer.

The build downloads the same pinned BOOX SDK dependencies as Lernstift and verifies their SHA-256 hashes. The Markdown reader packages markdown-it and Mermaid with the source mapping from the Mermaid Editor project. It renders embedded data images. Images referenced through external URLs or sibling files are outside the single-file import.

## Deutsch

Inkboard ist ein privater Android-Entwurf für BOOX-E‑Ink-Geräte. Die gepunktete Fläche lässt sich frei verschieben und zoomen. Jedes Projekt speichert sein Board und den letzten Ausschnitt auf dem Gerät.

- Über den Ordner in der Kopfzeile gelangst du in die Projektübersicht. Mit **+** erstellst du ein Projekt, über den Projektnamen öffnest du es und über den Stift benennst du es um. Inkboard speichert Änderungen automatisch. Das Diskettensymbol speichert sofort und bestätigt den Vorgang. Ein bereits gespeichertes Board erscheint nach dem Update beim deutschen Start als **Mein Board**.

- Mit **Stift**, **Rechteck**, **Ellipse** oder **Linie** zeichnen. Über das Symbol für die Strichstärke die Stärke für neue Zeichnungen ändern.
- Auf dem BOOX zeichnet der Stift und ein Finger verschiebt den Ausschnitt. Mit zwei Fingern zoomen. Mit **Hand** lässt sich der Ausschnitt auch per Stift verschieben.
- Flowchart-Form auswählen und den Stift für eine Vorschau über einen seitlichen Punkt halten. Auf den Punkt tippen, um einen Schritt anzulegen oder ein nahes Element zu verbinden. Vom Punkt zu einem anderen Element ziehen, um das Ziel selbst zu wählen. Auch Notizzettel und Markdown-Karten lassen sich verbinden.
- Im Modus **Auswahl** lange auf eine Form drücken, um sie zu kopieren oder den Formtyp zu wechseln. Lange auf die freie Fläche drücken, um die Kopie dort einzufügen. Doppelt auf eine Form tippen, um ihren Text direkt auf dem Board zu bearbeiten.
- Neben **Auswahl** die **Auswahlwerkzeuge** öffnen. Elemente einzeln an- und abwählen, ein Rechteck ziehen oder sie mit dem Lasso einkreisen. Die Flächenauswahl außerhalb der aktuellen Auswahl beginnen. Zum gemeinsamen Verschieben an einem markierten Element ziehen.
- Über **Aktionen für die Auswahl** in der Kopfzeile gruppieren, Gruppierungen aufheben oder ausgewählte Elemente löschen. Gruppen werden gespeichert. Beim Löschen gehen die Verbindungen der gelöschten Elemente mit. Rückgängig stellt die gesamte Änderung wieder her.
- Über die **Aktionen für die Auswahl** mehrere Elemente kopieren oder direkt duplizieren. Auf freier Fläche lange drücken, um sie einzufügen. Kopien erhalten eigene Gruppen- und Element-IDs, übernehmen interne Verbindungen und sind verschiebbar. Kanten oder Mittelpunkte ausrichten oder ab drei Elementen und Gruppen die Abstände gleichmäßig verteilen. Die Positionssperre schützt ausgewählte Elemente beim Ziehen und Ausrichten.
- Bei ausgewählter Verbindung die Endpunkte umhängen oder am quadratischen Griff den Verlauf ändern. Auf die Fläche eines Elements ziehen, um den Anschluss automatisch zu setzen, oder auf einen seitlichen Punkt für einen festen Anschluss. Doppeltippen setzt den Verlauf zurück.
- Die Verbindungseinstellungen bieten gerade, rechtwinklige und gekrümmte Verläufe, Pfeilspitzen an beiden Enden, Strichstärke, gestrichelte Linien und Linienbrücken. Über das Bearbeiten-Symbol Beschriftungen anlegen und anschließend entlang der Linie verschieben. Bei genügend Platz fügt das Einfügen-Symbol einen Schritt mitten in eine Verbindung ein.
- Markdown-Dateien über das Import-Symbol auswählen. Wenn der Android-Dateimanager Drag-and-drop unterstützt, lassen sie sich auch auf das Board ziehen. Jede Datei erscheint mit Name und formatierter Vorschau als Karte. Zum Öffnen die Karte im Modus **Auswahl** antippen.
- Im Dokument zwischen **Nur Quelltext**, **Quelltext und Vorschau** und **Nur Vorschau** umschalten. Ein Tipp auf eine Zeile oder ein gerendertes Element markiert die zugehörige Stelle. Markdown und eingebettete Mermaid-Diagramme werden offline gerendert. Inkboard speichert pro Datei eine lokale Kopie bis 1 MB und merkt sich die Ansicht.
- Mit **Notiz** Textkarten anlegen. Über **Auswahl** lassen sich Elemente verschieben und Notizen bearbeiten. Der **Radierer** löscht ganze Elemente.
- Die Minimap markiert den sichtbaren Ausschnitt. Hineintippen oder darin ziehen, um das Board zu navigieren. Über das Minimap-Symbol ein- oder ausblenden.
- Über das Einpassen-Symbol alle Elemente gleichzeitig anzeigen. Die Pfeile im Kopfbereich machen Schritte der aktuellen Sitzung rückgängig oder stellen sie wieder her.
- Beim ersten Start ist die Oberfläche Englisch. Über den Globus in der Projektübersicht lässt sich die Sprache wechseln. Die Auswahl wird gespeichert. Den Stift über ein Symbol halten oder das Symbol lange drücken, um die Beschriftung zu sehen.

Für den lokalen Build JDK 17, Node.js mit npm, Android SDK Platform 34 und Build Tools 34.0.0 verwenden. `ANDROID_SDK_ROOT` (oder `ANDROID_HOME`) setzen und `./build.sh` ausführen. Die erzeugte APK lässt sich ab Android 12 installieren.
