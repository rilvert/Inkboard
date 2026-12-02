// The Mermaid version bundled with the reader supplies both graph data and layout.
const shapes = new Map(Object.entries({
  squareRect: 'RECTANGLE', rect: 'RECTANGLE',
  roundedRect: 'ROUNDED_RECTANGLE', rounded: 'ROUNDED_RECTANGLE',
  circle: 'ELLIPSE', ellipse: 'ELLIPSE', diamond: 'DIAMOND',
  stadium: 'STADIUM', lean_right: 'PARALLELOGRAM', 'lean-r': 'PARALLELOGRAM',
  hexagon: 'HEXAGON', cylinder: 'CYLINDER', cyl: 'CYLINDER',
  subroutine: 'SUBROUTINE', 'fr-rect': 'SUBROUTINE',
}));
const arrowheads = new Map([
  ['arrow_open', ['NONE', 'NONE']],
  ['arrow_point', ['NONE', 'FILLED']],
  ['double_arrow_point', ['FILLED', 'FILLED']],
  ['arrow_circle', ['NONE', 'CIRCLE']],
  ['double_arrow_circle', ['CIRCLE', 'CIRCLE']],
  ['arrow_cross', ['NONE', 'CROSS']],
  ['double_arrow_cross', ['CROSS', 'CROSS']],
]);

export function readFlowchart(diagram, code) {
  if (diagram?.type !== 'flowchart-v2' || /^\s*(?:---[ \t]*$|%%\s*\{)|(?:^|;)\s*click\b/m.test(code)) return null;
  const db = diagram.db;
  const vertices = db.getVertices();
  const edges = db.getEdges();
  if (!vertices.size || vertices.size + edges.length > 3000
      || db.getSubGraphs().length || db.getClasses().size || db.getDiagramTitle()
      || db.getAccTitle() || db.getAccDescription() || edges.defaultStyle || edges.defaultInterpolate) return null;

  const nodes = [];
  for (const node of db.getData().nodes) {
    const vertex = vertices.get(node.id);
    const kind = shapes.get(node.shape);
    if (!vertex || !kind || vertex.styles.length || vertex.classes.length || vertex.link
        || vertex.haveCallback || db.getTooltip(node.id) || vertex.icon || vertex.img || vertex.form
        || vertex.pos || vertex.constraint || vertex.assetWidth !== undefined || vertex.assetHeight !== undefined
        || Object.keys(vertex.props ?? {}).length) return null;
    const label = plainLabel(vertex);
    if (label === null) return null;
    nodes.push({ id: vertex.id, domId: vertex.domId, kind, label });
  }
  if (nodes.length !== vertices.size) return null;

  const links = [];
  for (const edge of edges) {
    const heads = arrowheads.get(edge.type);
    if (!heads || edge.style || edge.classes.length || edge.interpolate || edge.animation || edge.animate !== undefined
        || edge.step !== undefined
        || !['normal', 'thick', 'dotted'].includes(edge.stroke)) return null;
    const label = plainLabel(edge);
    if (label === null) return null;
    links.push({ id: edge.id, from: edge.start, to: edge.end, label,
      fromHead: heads[0], toHead: heads[1], dashed: edge.stroke === 'dotted', width: edge.stroke === 'thick' ? 4 : 2 });
  }
  return { nodes, links };
}

function plainLabel({ text, labelType }) {
  if (typeof text !== 'string') return null;
  const label = text.replace(/<br\s*\/?>/gi, '\n').replace(/\r\n?/g, '\n');
  if (/<[a-z/!]|\$\$|\bfa[bsrldk]?:fa-/i.test(label)) return null;
  if (labelType === 'markdown' && /[*_~`\[\]<>\\]|^(?:\s*[-+#]|\s*\d+\.)\s/m.test(label)) return null;
  // Mermaid's parser leaves its entity placeholders in the graph data.
  const decoder = document.createElement('textarea');
  return label.replace(/ﬂ(°°|°)([\da-z]+)¶ß|&(#?[\da-z]+);/gi, (match, numeric, entity, html) => {
    decoder.innerHTML = html ? match : `&${numeric === '°°' ? '#' : ''}${entity};`;
    return decoder.value;
  });
}

export function layoutFlowchart(graph, svg) {
  if (!graph || !svg) return null;
  const transform = svg.getScreenCTM()?.inverse();
  if (!transform) return null;
  const elements = new Map([...svg.querySelectorAll('.node')].map(element => [element.id, element]));
  const paths = new Map([...svg.querySelectorAll('path.flowchart-link')].map(path => [path.dataset.id, path]));
  if (elements.size !== graph.nodes.length || paths.size !== graph.links.length) return null;

  const nodes = [];
  for (const { domId, ...node } of graph.nodes) {
    const outline = elements.get(`${svg.id}-${domId}`)?.querySelector('.label-container');
    const matrix = outline?.getScreenCTM();
    if (!matrix) return null;
    const { x, y, width, height } = outline.getBBox();
    const local = transform.multiply(matrix);
    const topLeft = new DOMPoint(x, y).matrixTransform(local);
    const bottomRight = new DOMPoint(x + width, y + height).matrixTransform(local);
    nodes.push({ ...node, x: topLeft.x, y: topLeft.y,
      width: bottomRight.x - topLeft.x, height: bottomRight.y - topLeft.y });
  }
  const links = [];
  for (const { id, ...link } of graph.links) {
    const path = paths.get(id);
    const matrix = path?.getScreenCTM();
    if (!matrix) return null;
    const midpoint = path.getPointAtLength(path.getTotalLength() / 2).matrixTransform(transform.multiply(matrix));
    links.push({ ...link, bendX: midpoint.x, bendY: midpoint.y });
  }
  return { nodes, links };
}
