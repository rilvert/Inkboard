package de.inkboard;

import android.app.AlertDialog;
import android.content.Context;

import java.util.function.Consumer;

final class MermaidTemplates {
    private static final class Template {
        final int label;
        final String source;

        Template(int label, String source) {
            this.label = label;
            this.source = source;
        }
    }

    private static final Template[] TEMPLATES = {
            new Template(R.string.mermaid_template_blank,
                    "flowchart TD\n"),
            new Template(R.string.mermaid_template_flowchart,
                    "flowchart TD\n"
                    + "  start([Start]) --> review{Ready?}\n"
                    + "  review -->|Yes| publish[Publish]\n"
                    + "  review -->|No| revise[Revise]\n"
                    + "  revise --> review\n"),
            new Template(R.string.mermaid_template_flowchart_elk,
                    "---\n"
                    + "config:\n"
                    + "  layout: elk\n"
                    + "---\n"
                    + "flowchart LR\n"
                    + "  subgraph intake[Request intake]\n"
                    + "    request@{ shape: doc, label: \"New request\" }\n"
                    + "    request --> review{Complete?}\n"
                    + "  end\n"
                    + "  review -->|Yes| approve([Approve])\n"
                    + "  review -.->|No| clarify[Ask for details]\n"
                    + "  clarify --> request\n"
                    + "  classDef done fill:#d8f3dc,stroke:#246c48\n"
                    + "  class approve done\n"),
            new Template(R.string.mermaid_template_flowchart_grid,
                    "---\n"
                    + "config:\n"
                    + "  layout: grid\n"
                    + "---\n"
                    + "flowchart LR\n"
                    + "  upload[Upload]@{ row: 1, column: 1 }\n"
                    + "  review[Review]@{ row: 1, column: 2 }\n"
                    + "  archive[Archive]@{ row: 2, column: 2 }\n"
                    + "  upload --> review --> archive\n"),
            new Template(R.string.mermaid_template_flowchart_layered,
                    "---\n"
                    + "config:\n"
                    + "  layout: layered\n"
                    + "  layered:\n"
                    + "    edgeRouting: stepped\n"
                    + "---\n"
                    + "flowchart LR\n"
                    + "  sample[Collect sample] --> validate{Validated?}\n"
                    + "  validate -->|Yes| analyze[Analyze]\n"
                    + "  validate -->|Retry| sample\n"),
            new Template(R.string.mermaid_template_swimlanes,
                    "swimlane-beta LR\n"
                    + "  subgraph Reception\n"
                    + "    arrival[Log delivery]\n"
                    + "  end\n"
                    + "  subgraph Warehouse\n"
                    + "    check[Check contents]\n"
                    + "    store[Store items]\n"
                    + "  end\n"
                    + "  arrival --> check --> store\n"),
            new Template(R.string.mermaid_template_sequence,
                    "sequenceDiagram\n"
                    + "  participant Visitor\n"
                    + "  participant Gallery\n"
                    + "  Visitor->>Gallery: Request a ticket\n"
                    + "  Gallery-->>Visitor: Send ticket\n"),
            new Template(R.string.mermaid_template_class,
                    "classDiagram\n"
                    + "  Exhibit \"1\" --> \"*\" Artwork : displays\n"
                    + "  class Artwork {\n"
                    + "    +String title\n"
                    + "    +int year\n"
                    + "  }\n"),
            new Template(R.string.mermaid_template_state,
                    "stateDiagram-v2\n"
                    + "  [*] --> Draft\n"
                    + "  Draft --> Scheduled: Confirm\n"
                    + "  Scheduled --> Published: Release\n"
                    + "  Published --> [*]\n"),
            new Template(R.string.mermaid_template_er,
                    "erDiagram\n"
                    + "  LIBRARY ||--o{ BOOK : keeps\n"
                    + "  BOOK {\n"
                    + "    string isbn PK\n"
                    + "    string title\n"
                    + "  }\n"),
            new Template(R.string.mermaid_template_journey,
                    "journey\n"
                    + "  title Community garden visit\n"
                    + "  section Arrival\n"
                    + "    Find the entrance: 3: Visitor\n"
                    + "    Get a map: 5: Visitor, Volunteer\n"
                    + "  section Departure\n"
                    + "    Return the map: 4: Visitor\n"),
            new Template(R.string.mermaid_template_gantt,
                    "gantt\n"
                    + "  title Exhibition preparation\n"
                    + "  dateFormat YYYY-MM-DD\n"
                    + "  section Setup\n"
                    + "    Select pieces :select, 2027-01-04, 4d\n"
                    + "    Install displays :after select, 3d\n"),
            new Template(R.string.mermaid_template_pie,
                    "pie showData\n"
                    + "  title Library collection\n"
                    + "  \"Fiction\" : 48\n"
                    + "  \"Non-fiction\" : 37\n"
                    + "  \"Comics\" : 15\n"),
            new Template(R.string.mermaid_template_quadrant,
                    "quadrantChart\n"
                    + "  title Workshop ideas\n"
                    + "  x-axis Low effort --> High effort\n"
                    + "  y-axis Small audience --> Large audience\n"
                    + "  quadrant-1 Plan ahead\n"
                    + "  quadrant-2 Schedule soon\n"
                    + "  Demo: [0.24, 0.79]\n"
                    + "  Course: [0.76, 0.83]\n"),
            new Template(R.string.mermaid_template_requirement,
                    "requirementDiagram\n"
                    + "  requirement readable_signage {\n"
                    + "    id: 1\n"
                    + "    text: Signs must be readable from five meters.\n"
                    + "    risk: low\n"
                    + "    verifymethod: demonstration\n"
                    + "  }\n"
                    + "  element entrance_sign {\n"
                    + "    type: printed\n"
                    + "  }\n"
                    + "  entrance_sign - satisfies -> readable_signage\n"),
            new Template(R.string.mermaid_template_use_case,
                    "usecase-beta\n"
                    + "  actor Member\n"
                    + "  systemBoundary Library\n"
                    + "    Borrow(\"Borrow a book\")\n"
                    + "    Renew(\"Renew a loan\")\n"
                    + "  end\n"
                    + "  Member --> Borrow\n"
                    + "  Member --> Renew\n"),
            new Template(R.string.mermaid_template_git_graph,
                    "gitGraph\n"
                    + "  commit id: \"Initial draft\"\n"
                    + "  branch review\n"
                    + "  checkout review\n"
                    + "  commit id: \"Revise draft\"\n"
                    + "  checkout main\n"
                    + "  merge review\n"),
            new Template(R.string.mermaid_template_c4_context,
                    "C4Context\n"
                    + "  Person(member, \"Member\")\n"
                    + "  System(catalog, \"Library catalog\", \"Find available books\")\n"
                    + "  Rel(member, catalog, \"Searches\")\n"),
            new Template(R.string.mermaid_template_c4_container,
                    "C4Container\n"
                    + "  Container_Boundary(catalog, \"Library catalog\") {\n"
                    + "    Container(site, \"Catalog site\", \"Web application\")\n"
                    + "    ContainerDb(data, \"Catalog records\", \"Database\")\n"
                    + "  }\n"
                    + "  Rel(site, data, \"Reads\")\n"),
            new Template(R.string.mermaid_template_c4_component,
                    "C4Component\n"
                    + "  Container_Boundary(catalog, \"Library catalog\") {\n"
                    + "    Component(search, \"Search\", \"HTTP handler\")\n"
                    + "    Component(index, \"Book index\", \"Search index\")\n"
                    + "  }\n"
                    + "  Rel(search, index, \"Queries\")\n"),
            new Template(R.string.mermaid_template_c4_dynamic,
                    "C4Dynamic\n"
                    + "  Container(site, \"Catalog site\", \"Web application\")\n"
                    + "  ContainerDb(data, \"Catalog records\", \"Database\")\n"
                    + "  Rel(site, data, \"Find available books\")\n"
                    + "  Rel(data, site, \"Return matches\")\n"),
            new Template(R.string.mermaid_template_c4_deployment,
                    "C4Deployment\n"
                    + "  Deployment_Node(server, \"Library server\", \"Linux\") {\n"
                    + "    Container(site, \"Catalog site\", \"Web application\")\n"
                    + "    ContainerDb(data, \"Catalog records\", \"Database\")\n"
                    + "  }\n"
                    + "  Rel(site, data, \"Reads\")\n"),
            new Template(R.string.mermaid_template_mindmap,
                    "mindmap\n"
                    + "  root((Weekend))\n"
                    + "    Outdoors\n"
                    + "      Walk\n"
                    + "      Picnic\n"
                    + "    Indoors\n"
                    + "      Reading\n"
                    + "      Drawing\n"),
            new Template(R.string.mermaid_template_timeline,
                    "timeline\n"
                    + "  title Renovation milestones\n"
                    + "  2025 : Survey the building\n"
                    + "  2026 : Restore the reading room\n"
                    + "  2027 : Reopen the library\n"),
            new Template(R.string.mermaid_template_zenuml,
                    "zenuml\n"
                    + "  Patron->Library: Request a renewal\n"
                    + "  Library->Patron: Confirm the new date\n"),
            new Template(R.string.mermaid_template_sankey,
                    "sankey-beta\n"
                    + "  Rain,Reservoir,80\n"
                    + "  Rain,Soil,20\n"
                    + "  Reservoir,Garden,50\n"
                    + "  Reservoir,Storage,30\n"),
            new Template(R.string.mermaid_template_xy,
                    "xychart-beta\n"
                    + "  title \"Garden visitors\"\n"
                    + "  x-axis [April, May, June]\n"
                    + "  y-axis \"Visitors\" 0 --> 100\n"
                    + "  bar [25, 55, 80]\n"
                    + "  line [30, 50, 75]\n"),
            new Template(R.string.mermaid_template_block,
                    "block-beta\n"
                    + "  columns 2\n"
                    + "  intake[\"Intake\"] archive[(\"Archive\")]\n"
                    + "  intake --> archive\n"),
            new Template(R.string.mermaid_template_packet,
                    "packet-beta\n"
                    + "  0-3: \"Version\"\n"
                    + "  4-7: \"Flags\"\n"
                    + "  8-15: \"Length\"\n"
                    + "  16-31: \"Data\"\n"),
            new Template(R.string.mermaid_template_kanban,
                    "kanban\n"
                    + "  todo[To do]\n"
                    + "    signs[Print signs]\n"
                    + "  doing[In progress]\n"
                    + "    shelves[Assemble shelves]\n"
                    + "  done[Done]\n"
                    + "    paint[Paint the room]\n"),
            new Template(R.string.mermaid_template_architecture,
                    "architecture-beta\n"
                    + "  group branch(cloud)[Library branch]\n"
                    + "  service catalog(server)[Catalog] in branch\n"
                    + "  service records(database)[Records] in branch\n"
                    + "  catalog:R -- L:records\n"),
            new Template(R.string.mermaid_template_radar,
                    "radar-beta\n"
                    + "  axis timing[\"Timing\"], room[\"Room\"], materials[\"Materials\"]\n"
                    + "  curve workshop[\"Workshop\"]{3, 5, 4}\n"
                    + "  max 5\n"
                    + "  min 0\n"),
            new Template(R.string.mermaid_template_event_modeling,
                    "eventmodeling\n"
                    + "  tf 01 ui RenewalForm\n"
                    + "  tf 02 cmd RenewLoan\n"
                    + "  tf 03 evt LoanRenewed\n"
                    + "  tf 04 rmo DueDate ->> 03\n"),
            new Template(R.string.mermaid_template_treemap,
                    "treemap-beta\n"
                    + "  \"Collections\"\n"
                    + "    \"Print\"\n"
                    + "      \"Novels\": 50\n"
                    + "      \"Journals\": 30\n"
                    + "    \"Digital\"\n"
                    + "      \"Audio\": 20\n"),
            new Template(R.string.mermaid_template_venn,
                    "venn-beta\n"
                    + "  title \"Library collections\"\n"
                    + "  set Print\n"
                    + "  set Audio\n"
                    + "  union Print,Audio[\"Both formats\"]\n"),
            new Template(R.string.mermaid_template_ishikawa,
                    "ishikawa-beta\n"
                    + "  Unreadable signs\n"
                    + "  Materials\n"
                    + "    Faded ink\n"
                    + "    Shiny paper\n"
                    + "  Placement\n"
                    + "    Low lighting\n"
                    + "    Long viewing distance\n"),
            new Template(R.string.mermaid_template_wardley,
                    "wardley-beta\n"
                    + "  title Library search\n"
                    + "  anchor Reader [0.95, 0.72]\n"
                    + "  component Catalog [0.75, 0.60]\n"
                    + "  component Book index [0.60, 0.80]\n"
                    + "  Reader -> Catalog\n"
                    + "  Catalog -> Book index\n"),
            new Template(R.string.mermaid_template_cynefin,
                    "cynefin-beta\n"
                    + "  title Learning support\n"
                    + "  clear\n"
                    + "    \"Share the schedule\"\n"
                    + "  complicated\n"
                    + "    \"Plan room capacity\"\n"
                    + "  complex\n"
                    + "    \"Improve participation\"\n"),
            new Template(R.string.mermaid_template_tree,
                    "treeView-beta\n"
                    + "  library/\n"
                    + "    collections/\n"
                    + "      books.csv\n"
                    + "      audio.csv\n"
                    + "    hours.txt\n"),
            new Template(R.string.mermaid_template_agentflow,
                    "agentflow TB\n"
                    + "  flow reviewer[\"Document review\"]\n"
                    + "    draft[\"Receive draft\"]@{ shape: input }\n"
                    + "    review[\"Check draft\"]@{ shape: task }\n"
                    + "    draft --> review\n"
                    + "  end\n"),
            new Template(R.string.mermaid_template_railroad,
                    "railroad-beta\n"
                    + "  title Library code\n"
                    + "  code = sequence(terminal(\"LIB\"), nonterminal(\"number\"));\n"
                    + "  number = oneOrMore(terminal(\"digit\"));\n"),
            new Template(R.string.mermaid_template_railroad_ebnf,
                    "railroad-ebnf-beta\n"
                    + "  title Shelf code\n"
                    + "  code = \"S\" digit+ ;\n"
                    + "  digit = \"1\" | \"2\" | \"3\" ;\n"),
            new Template(R.string.mermaid_template_railroad_abnf,
                    "railroad-abnf-beta\n"
                    + "  title Shelf code\n"
                    + "  code = \"S\" 1*DIGIT ;\n"),
            new Template(R.string.mermaid_template_railroad_peg,
                    "railroad-peg-beta\n"
                    + "  title Shelf code\n"
                    + "  Code <- \"S\" Digit+ ;\n"
                    + "  Digit <- \"1\" / \"2\" / \"3\" ;\n"),
            new Template(R.string.mermaid_template_info,
                    "info\n"),
    };

    static void choose(Context context, Consumer<String> onChoose) {
        CharSequence[] labels = new CharSequence[TEMPLATES.length];
        for (int i = 0; i < TEMPLATES.length; i++) {
            labels[i] = context.getText(TEMPLATES[i].label);
        }
        new AlertDialog.Builder(context)
                .setTitle(R.string.mermaid_template_title)
                .setItems(labels, (dialog, index) -> onChoose.accept(TEMPLATES[index].source))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private MermaidTemplates() {}
}
