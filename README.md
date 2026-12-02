# Inkboard

Inkboard is a private Android whiteboard prototype for BOOX E Ink tablets. The canvas pans in any direction and keeps drawings, objects, and the last viewport on the device.

## Manage projects

Open the folder in the board header to see saved projects. Tap **+** to create a project or tap its name to open it. Use the folder-plus icon to create nested folders. The menu beside each entry lets you rename it, move it to another folder, or delete a project or empty folder. Inkboard saves changes automatically. The disk icon saves immediately and confirms success. Each project stores its own board and viewport on the device. A board saved with an earlier version appears as **My Board** on upgrade.

## Use the board

- Draw with **Pen** or drag out a **Rectangle**, **Ellipse**, or **Line**. Tap **Pen settings** in the bottom bar to set the width and choose a color for new freehand strokes.
- On BOOX, a single touch on the canvas is ignored in **Pen** mode. Use two fingers together to pan or zoom between strokes. **Hand** also supports one-finger panning.
- Draw flowcharts with rectangles, ellipses, and decision diamonds. **Diagram shapes** also offers rounded rectangles, stadiums, parallelograms, hexagons, database cylinders, and subroutines. Select a shape and hover over a side port for a preview. Tap it to connect to a nearby object or add a new step. Drag the port to choose the target yourself. Line and Arrow also connect shapes, notes, and Markdown cards.
- In **Select**, hold a shape to copy it or switch its shape type. Hold a blank spot to paste a copy there. Double-tap a shape to edit its text. Choose the size, bold, italic, or underline for the whole label. Shapes grow to fit wrapped text and manual line breaks.
- Open **Selection tools** next to **Select** to toggle individual objects, drag an outline, or draw a lasso. Start an area selection outside the current selection. Drag any selected member to move all selected items.
- Select a hand-drawn sketch and choose **Selection actions → Convert sketch to Inkboard diagram**. Recognized rectangles, rounded rectangles, ellipses, diamonds, lines, and arrows become editable board elements. Handwriting inside shapes and near connections can become editable labels. On BOOX firmware with the local handwriting service and the installed language pack, Inkboard suggests text in the app’s language (German or English). Review or correct each label and leave a field blank to keep its original strokes. Undo restores the sketch in one step.
- Use **Selection actions** in the header to group, ungroup, or delete the selection. Groups are stored on the board. Deletion also removes connections attached to deleted nodes. Undo restores the entire change.
- In **Selection actions**, copy or duplicate selected items. Hold a blank spot to paste. Copies keep groups and internal connections, with fresh identities and unlocked positions. Align edges or centers, or distribute at least three objects or groups with equal gaps. Lock the positions of selected items to protect them from drags and alignment.
- Select a connection to drag either endpoint, move its square route handle, or change its style. Drag onto the body for an automatic attachment or onto a side port for a fixed attachment. Double-tap a route handle to reset it.
- The connection settings offer straight, right-angle, and curved routes, arrowheads at either end, width, dashes, and line jumps for straight and right-angle routes. Use the edit icon to add labels, then drag them along the line. When there is room, the insert icon adds a shape in the middle and keeps both sides connected.
- Open **Add to board** to add text, sticky notes, cards, frames, tables, mind maps, Kanban boards, timelines, or Markdown documents. **Bulk sticky notes** creates one note per line. Double-tap an object or use the edit button to change its contents.
- Use **Selection actions** to filter a selection by object type, move it to a layer, wrap it in a frame, or save it as a reusable template. Drag the selection handles to resize or rotate supported objects.
- Open **Board tools** to find text, navigate and present frames, manage layers, or change the grid and background. You can show selection dimensions and turn on snapping to the grid.
- Use **Board tools** to import Markdown files, standalone Mermaid files (`.mmd` and `.mermaid`), images, or PDFs. You can also drop them onto the board from Android file managers that support drag and drop. Open Markdown cards to read their formatted contents, or edit an image or PDF to crop the image or flip through pages.
- Use **Export board** to write a PNG, PDF, or CSV file. PDF export uses one page per visible frame when the board has frames. To export a single frame, use its edit menu.
- Tap the Mermaid icon next to **Pen** to create a `.mmd` or a `.md` file with a Mermaid block. Edit the source alongside its live offline preview, then save to the board or export the file. The editor also offers source-only and preview-only views. Tap a line or a diagram element in the split editor to highlight the matching element or source line. **Open selection in Mermaid editor** opens an editable diagram from the selection. Use **Export file** in the editor to save a copy to the board, replace the original selection when supported, or export a file. Replacing keeps connections to the rest of the board and can be undone in one step.
- The reader has source-only, split, and preview-only modes. Click a source line or a rendered element to highlight its match. Markdown, fenced Mermaid blocks, and standalone Mermaid files render offline. Each imported file is stored as a local copy, up to 1 MB. A file's mode is remembered. In the formatted view, use the Mermaid icon to select individual diagrams or all diagrams. You can add them as separate cards with editable Mermaid source or use **Convert to editable board elements**. Supported flowcharts become individual shapes and connections with editable labels. When an Inkboard export still includes matching board data, the conversion restores the original elements and their relative positions. If any selected diagram contains unsupported features, the conversion stops before inserting any of the diagrams.
- Use **Highlighter** to add translucent strokes. **Eraser** removes whole objects.
- The minimap marks the current viewport. Tap or drag within it to move around the board. Toggle it with the minimap icon.
- Tap the fit icon to bring all items into view. Use the arrows in the header to undo and redo edits in the current session.
- The app opens in English on first launch. Use the globe in the project overview to change the language. Inkboard remembers the choice. Hover over an icon with the stylus or touch and hold it to see its label.

Projects use app-private storage. On compatible BOOX firmware, freehand ink uses the low-latency pen path from Lernstift. The app uses Android stylus input if that path is unavailable and supports touch drawing when running in an Android emulator.

## Build

Use JDK 17, Node.js with npm, Android SDK Platform 34, and Build Tools 34.0.0. Set `ANDROID_SDK_ROOT` (or `ANDROID_HOME`) and run `./build.sh`. The local signing key is created in `.build/`. The script creates and verifies `Inkboard.apk`. Install it on a BOOX running Android 12 or newer.

The build downloads the same pinned BOOX SDK dependencies as Lernstift and verifies their SHA-256 hashes. The Markdown reader packages markdown-it and Mermaid with the source mapping from the Mermaid Editor project. It renders embedded data images. Images referenced through external URLs or sibling files are outside the single-file import.
