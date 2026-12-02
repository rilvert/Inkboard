import svgpath from 'svgpath';

const svgNamespace = 'http://www.w3.org/2000/svg';
const commands = { M: 0, L: 1, Q: 2, C: 3, Z: 4 };
const definitions = new Set(['defs', 'style', 'title', 'desc', 'metadata', 'marker', 'symbol',
  'clipPath', 'mask', 'pattern', 'filter', 'linearGradient', 'radialGradient']);
const maxItems = 12000;
const maxCoordinates = 500000;

function geometry(element) {
  const number = name => element[name]?.baseVal?.value ?? 0;
  switch (element.localName) {
    case 'path': return element.getAttribute('d');
    case 'line': return `M${number('x1')},${number('y1')}L${number('x2')},${number('y2')}`;
    case 'polyline':
    case 'polygon': {
      const points = Array.from(element.points, point => `${point.x},${point.y}`);
      return points.length ? 'M' + points.join('L') + (element.localName === 'polygon' ? 'Z' : '') : null;
    }
    case 'circle':
    case 'ellipse': {
      const cx = number('cx'), cy = number('cy');
      const rx = number('r') || number('rx'), ry = number('r') || number('ry');
      if (!rx || !ry) return null;
      return `M${cx - rx},${cy}A${rx},${ry} 0 1,0 ${cx + rx},${cy}A${rx},${ry} 0 1,0 ${cx - rx},${cy}Z`;
    }
    case 'rect': {
      const x = number('x'), y = number('y');
      const w = number('width'), h = number('height');
      const rx = Math.min(w / 2, number('rx') || number('ry'));
      const ry = Math.min(h / 2, number('ry') || number('rx'));
      return rectangle(x, y, w, h, rx, ry);
    }
    default: return null;
  }
}

function rectangle(x, y, w, h, rx = 0, ry = rx) {
  if (w <= 0 || h <= 0) return null;
  if (!rx || !ry) return `M${x},${y}h${w}v${h}h${-w}Z`;
  return `M${x + rx},${y}H${x + w - rx}a${rx},${ry} 0 0,1 ${rx},${ry}`
    + `V${y + h - ry}a${rx},${ry} 0 0,1 ${-rx},${ry}`
    + `H${x + rx}a${rx},${ry} 0 0,1 ${-rx},${-ry}V${y + ry}a${rx},${ry} 0 0,1 ${rx},${-ry}Z`;
}

function matrixValues(matrix) {
  return [matrix.a, matrix.b, matrix.c, matrix.d, matrix.e, matrix.f];
}

function point(matrix, x, y) {
  return new DOMPoint(x, y).matrixTransform(matrix);
}

function referencedElement(value, root) {
  const id = /#([^"')]+)["']?\)?$/.exec(value ?? '')?.[1];
  if (!id) return null;
  return root.querySelector('#' + CSS.escape(id));
}

function viewBoxMatrix(box, width, height, aspectRatio) {
  if (!box?.width || !box.height) return new DOMMatrix();
  const align = aspectRatio?.align ?? 6;
  let sx = width / box.width, sy = height / box.height;
  if (align === 1) return new DOMMatrix().scale(sx, sy).translate(-box.x, -box.y);
  sx = sy = (aspectRatio?.meetOrSlice === 2 ? Math.max : Math.min)(sx, sy);
  return new DOMMatrix()
    .translate((width - box.width * sx) * ((align - 2) % 3) / 2,
      (height - box.height * sy) * Math.floor((align - 2) / 3) / 2)
    .scale(sx, sy).translate(-box.x, -box.y);
}

function lengthScale(matrix) {
  return Math.sqrt((matrix.a ** 2 + matrix.b ** 2 + matrix.c ** 2 + matrix.d ** 2) / 2);
}

function displayText(value, style) {
  return /^(pre|break-spaces)/.test(style.whiteSpace) ? value : value.replace(/\s+/gu, ' ');
}

export function layoutDrawing(svg) {
  const screen = svg?.getScreenCTM();
  if (!screen) return null;
  const toBoard = new DOMMatrix(matrixValues(screen)).inverse();
  const items = [];
  let coordinateCount = 0;
  let group = 0;
  const swatch = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
  swatch.canvas.width = 1;
  swatch.canvas.height = 1;
  const colors = new Map();

  function color(value, opacity, context) {
    if (!value || value === 'none' || !(opacity > 0)) return 0;
    if (value === 'context-fill') return context?.fill ?? 0;
    if (value === 'context-stroke') return context?.stroke ?? 0;
    const paint = referencedElement(value, svg);
    if (paint) {
      const stops = paint.querySelectorAll('stop');
      const stop = stops[Math.floor(stops.length / 2)];
      if (stop) {
        const style = getComputedStyle(stop);
        return color(style.stopColor, opacity * Number(style.stopOpacity));
      }
      return 0;
    }
    const key = value + '/' + opacity;
    if (colors.has(key)) return colors.get(key);
    swatch.clearRect(0, 0, 1, 1);
    swatch.fillStyle = 'transparent';
    swatch.fillStyle = value;
    swatch.globalAlpha = Math.min(1, opacity);
    swatch.fillRect(0, 0, 1, 1);
    const [r, g, b, a] = swatch.getImageData(0, 0, 1, 1).data;
    const result = (a << 24) | (r << 16) | (g << 8) | b;
    colors.set(key, result);
    return result;
  }

  function add(item) {
    coordinateCount += item.points?.length ?? 0;
    if (items.length >= maxItems || coordinateCount > maxCoordinates) {
      throw new Error('Diagram contains too much vector geometry');
    }
    items.push(item);
  }

  function pathItem(data, matrix, paint, groupId) {
    if (!data || (!paint.fill && !paint.stroke)) return;
    const path = svgpath(data).unshort().unarc().abs().matrix(matrixValues(matrix));
    const segments = [];
    let left = Infinity, top = Infinity, right = -Infinity, bottom = -Infinity;
    path.iterate(([type, ...coordinates], index, x, y) => {
      if (type === 'H') coordinates.push(y);
      if (type === 'V') coordinates.unshift(x);
      for (let i = 0; i < coordinates.length; i += 2) {
        left = Math.min(left, coordinates[i]);
        right = Math.max(right, coordinates[i]);
        top = Math.min(top, coordinates[i + 1]);
        bottom = Math.max(bottom, coordinates[i + 1]);
      }
      segments.push([commands[type] ?? commands.L, ...coordinates]);
    });
    if (path.err || segments.length < 2 || !Number.isFinite(left + top + right + bottom)) return;
    const w = Math.max(0.125, right - left), h = Math.max(0.125, bottom - top);
    const { fill, stroke, width = 0, evenOdd = 0, cap = 0, join = 0, miter = 4,
      dash = [], dashOffset = 0 } = paint;
    // The style header and normalized coordinates are read by BoardVector.
    const points = [evenOdd, cap, join, miter, dashOffset, dash.length, ...dash];
    for (const [command, ...coordinates] of segments) {
      points.push(command);
      for (let i = 0; i < coordinates.length; i += 2) {
        points.push(Math.round((coordinates[i] - left) / w * 100000) / 100000,
          Math.round((coordinates[i + 1] - top) / h * 100000) / 100000);
      }
    }
    add({ type: 'path', x: left, y: top, w, h, width, fill, stroke, points, group: groupId });
  }

  function paintStyle(style, matrix, opacity, context) {
    const scale = lengthScale(matrix);
    let dash = style.strokeDasharray === 'none' ? [] : style.strokeDasharray.split(/[,\s]+/)
      .map(value => Math.max(0.01, parseFloat(value) * scale));
    if (dash.length > 64 || dash.some(value => !Number.isFinite(value))) dash = [];
    if (dash.length % 2) dash = dash.concat(dash);
    return {
      fill: color(style.fill, opacity * Number(style.fillOpacity), context),
      stroke: color(style.stroke, opacity * Number(style.strokeOpacity), context),
      width: (parseFloat(style.strokeWidth) || 0) * scale,
      evenOdd: Number(style.fillRule === 'evenodd'),
      cap: Math.max(0, ['butt', 'round', 'square'].indexOf(style.strokeLinecap)),
      join: Math.max(0, ['miter', 'round', 'bevel'].indexOf(style.strokeLinejoin)),
      miter: parseFloat(style.strokeMiterlimit) || 4,
      dash,
      dashOffset: -(parseFloat(style.strokeDashoffset) || 0) * scale,
    };
  }

  function markerAt(element, marker, end, matrix, opacity, context, groupId, strokeWidth) {
    const length = element.getTotalLength();
    if (!(length > 0)) return;
    const tip = element.getPointAtLength(end ? length : 0);
    const near = element.getPointAtLength(end ? Math.max(0, length - 0.1) : Math.min(0.1, length));
    const orient = marker.getAttribute('orient') ?? '0';
    const direction = Math.atan2(tip.y - near.y, tip.x - near.x) * 180 / Math.PI;
    const angle = orient.startsWith('auto')
      ? direction + (!end && orient === 'auto' ? 180 : 0) : marker.orientAngle.baseVal.value;
    const scale = marker.markerUnits.baseVal === 1 ? 1 : strokeWidth;
    const viewport = viewBoxMatrix(marker.viewBox.baseVal, marker.markerWidth.baseVal.value,
      marker.markerHeight.baseVal.value, marker.preserveAspectRatio.baseVal);
    const anchor = point(viewport, marker.refX.baseVal.value, marker.refY.baseVal.value);
    const transform = matrix.translate(tip.x, tip.y).rotate(angle).scale(scale)
      .translate(-anchor.x, -anchor.y).multiply(viewport);
    for (const child of marker.children) visit(child, transform, opacity, context, groupId);
  }

  function textItem(value, style, start, width, matrix, fill, fontScale = 1) {
    const size = parseFloat(style.fontSize) * Math.hypot(matrix.c, matrix.d) * fontScale;
    const advance = width * Math.hypot(matrix.a, matrix.b);
    if (!value.trim() || !fill || !(size > 0) || !(advance > 0)) return;
    const origin = point(matrix, start.x, start.y);
    const font = /monospace/i.test(style.fontFamily) ? 'MONOSPACE'
      : /(?:^|[,\s])serif(?:,|$)/i.test(style.fontFamily) ? 'SERIF' : 'DEFAULT';
    const flags = (Number(style.fontWeight) >= 600 ? 1 : 0)
      | (style.fontStyle !== 'normal' ? 2 : 0)
      | (style.textDecorationLine.includes('underline') ? 4 : 0)
      | (style.textDecorationLine.includes('line-through') ? 8 : 0);
    add({ type: 'text', value, x: origin.x, y: origin.y,
      w: advance, size, font, flags, fill,
      angle: Math.atan2(matrix.b, matrix.a) * 180 / Math.PI });
  }

  function svgText(element, matrix, opacity, context) {
    const style = getComputedStyle(element);
    if (style.display === 'none' || style.visibility !== 'visible') return;
    let offset = 0;
    for (const child of element.childNodes) {
      if (child.nodeType === Node.ELEMENT_NODE && typeof child.getNumberOfChars === 'function') {
        svgText(child, matrix, opacity * Number(getComputedStyle(child).opacity), context);
        offset += child.getNumberOfChars();
      } else if (child.nodeType === Node.TEXT_NODE && child.data.trim()) {
        const value = displayText(child.data, style).trim();
        const length = Math.min(value.length, element.getNumberOfChars() - offset);
        if (length <= 0) continue;
        const start = element.getStartPositionOfChar(offset);
        const end = element.getEndPositionOfChar(offset + length - 1);
        textItem(value, style, { x: Math.min(start.x, end.x), y: start.y },
          Math.abs(end.x - start.x) || element.getSubStringLength(offset, length), matrix,
          color(style.fill, opacity * Number(style.fillOpacity), context));
        offset += length;
      }
    }
  }

  function htmlText(node, style, opacity, screenScale) {
    const value = displayText(node.data, style);
    if (!value.trim()) return;
    const fill = color(style.color, opacity);
    const range = document.createRange();
    range.selectNodeContents(node);
    const boxes = Array.from(range.getClientRects());
    const htmlMatrix = toBoard;
    const fontSize = parseFloat(style.fontSize) * screenScale;
    const addLine = (text, box, left = box.left, right = box.right) => {
      if (box.height <= 0) return;
      textItem(text, style, { x: left, y: box.top + (box.height - fontSize) / 2 + fontSize * 0.8 },
        right - left, htmlMatrix, fill, screenScale);
    };
    if (boxes.length === 1) {
      addLine(value.trim(), boxes[0]);
      return;
    }
    const lines = [];
    for (const word of node.data.matchAll(/\S+/gu)) {
      range.setStart(node, word.index);
      range.setEnd(node, word.index + word[0].length);
      const box = range.getBoundingClientRect();
      let line = lines.find(candidate => Math.abs(candidate.box.top - box.top) < 1);
      if (!line) {
        line = { box, left: box.left, right: box.right, words: [] };
        lines.push(line);
      }
      line.left = Math.min(line.left, box.left);
      line.right = Math.max(line.right, box.right);
      line.words.push(word[0]);
    }
    for (const { words, box, left, right } of lines) addLine(words.join(' '), box, left, right);
  }

  function html(element, inheritedOpacity, screenScale) {
    const style = getComputedStyle(element);
    const opacity = inheritedOpacity * Number(style.opacity);
    if (style.display === 'none' || style.visibility !== 'visible' || !opacity) return;
    for (const box of element.getClientRects()) {
      if (box.width <= 0 || box.height <= 0) continue;
      const { x, y, width: w, height: h } = box;
      const fill = color(style.backgroundColor, opacity);
      const radius = Math.min(w / 2, h / 2, (parseFloat(style.borderTopLeftRadius) || 0) * screenScale);
      if (fill) pathItem(rectangle(x, y, w, h, radius), toBoard, { fill, stroke: 0 });
      const borders = [
        ['Top', x, y, x + w, y], ['Right', x + w, y, x + w, y + h],
        ['Bottom', x, y + h, x + w, y + h], ['Left', x, y, x, y + h],
      ];
      for (const [side, x1, y1, x2, y2] of borders) {
        const width = parseFloat(style['border' + side + 'Width']) * lengthScale(toBoard) * screenScale;
        const type = style['border' + side + 'Style'];
        if (!width || type === 'none' || type === 'hidden') continue;
        const stroke = color(style['border' + side + 'Color'], opacity);
        const dash = type === 'dashed' ? [4 * width, 3 * width] : type === 'dotted' ? [width, width] : [];
        pathItem(`M${x1},${y1}L${x2},${y2}`, toBoard, { fill: 0, stroke, width, dash });
      }
    }
    for (const child of element.childNodes) {
      if (child.nodeType === Node.TEXT_NODE) htmlText(child, style, opacity, screenScale);
      if (child.nodeType !== Node.ELEMENT_NODE || ['style', 'script', 'template'].includes(child.localName)) continue;
      if (child.namespaceURI === svgNamespace) visit(child, null, opacity);
      else html(child, opacity, screenScale);
    }
  }

  const references = new Set();
  function visit(element, parentMatrix, inheritedOpacity, context, inheritedGroup) {
    const kind = element.localName;
    if (definitions.has(kind) || element.classList.contains('sync-indicator')) return;
    const style = getComputedStyle(element);
    const opacity = inheritedOpacity * Number(style.opacity);
    if (style.display === 'none' || style.visibility !== 'visible' || !opacity) return;
    if (kind === 'foreignObject') {
      const ctm = element.getScreenCTM();
      if (ctm) for (const child of element.children) html(child, opacity, lengthScale(ctm));
      return;
    }
    const transform = element.transform?.baseVal;
    let matrix = parentMatrix;
    if (parentMatrix) {
      for (let i = 0; i < (transform?.numberOfItems ?? 0); i++) {
        matrix = matrix.multiply(new DOMMatrix(matrixValues(transform.getItem(i).matrix)));
      }
    } else {
      const ctm = element.getScreenCTM?.();
      if (!ctm) return;
      matrix = toBoard.multiply(new DOMMatrix(matrixValues(ctm)));
    }
    if (kind === 'text') {
      svgText(element, matrix, opacity, context);
      return;
    }
    if (kind === 'use') {
      const reference = referencedElement(element.href.baseVal, svg);
      if (!reference || references.has(reference) || references.size >= 24) return;
      references.add(reference);
      const placement = matrix.translate(element.x.baseVal.value, element.y.baseVal.value);
      const shape = paintStyle(style, matrix, opacity, context);
      if (['symbol', 'svg'].includes(reference.localName)) {
        const box = reference.viewBox.baseVal;
        const viewport = viewBoxMatrix(box, element.width.baseVal.value || box.width,
          element.height.baseVal.value || box.height, reference.preserveAspectRatio.baseVal);
        for (const child of reference.children) visit(child, placement.multiply(viewport), opacity, shape, inheritedGroup);
      } else {
        visit(reference, placement, opacity, shape, inheritedGroup);
      }
      references.delete(reference);
      return;
    }
    const data = geometry(element);
    if (data) {
      const start = referencedElement(style.markerStart, svg);
      const end = referencedElement(style.markerEnd, svg);
      const groupId = inheritedGroup ?? (start || end ? ++group : 0);
      const paint = paintStyle(style, matrix, opacity, context);
      pathItem(data, matrix, paint, groupId);
      const strokeWidth = parseFloat(style.strokeWidth) || 1;
      if (start) markerAt(element, start, false, matrix, opacity, paint, groupId, strokeWidth);
      if (end) markerAt(element, end, true, matrix, opacity, paint, groupId, strokeWidth);
      return;
    }
    for (const child of element.children) visit(child, parentMatrix ? matrix : null, opacity, context, inheritedGroup);
  }

  visit(svg, null, 1);
  return items.length ? { items } : null;
}
