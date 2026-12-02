// Uses the same Markdown and Mermaid token-to-line mapping as Mermaid Editor.
import MarkdownIt from 'markdown-it';
import mermaid from 'mermaid';
import { buildSyncMap, errorLine } from './sync.js';
import { readFlowchart, layoutFlowchart } from './native-flowchart.js';

const sourcePane = document.querySelector('#source');
const previewPane = document.querySelector('#preview');
const article = previewPane.querySelector('article');
const svgNS = 'http://www.w3.org/2000/svg';
const markdown = new MarkdownIt({ html: false, linkify: true, breaks: false });
const boardSnapshot = /^%% inkboard-board-v1 [A-Za-z0-9_-]+[ \t]*$/;
let lines = [];
let blocks = [];
let mode = 'preview';
let line = -1;
let diagramId = 0;
let documentId = 0;
let revision;
let selectedSource;
let selectedPreview;
let diagramSelection;

mermaid.initialize({
  startOnLoad: false,
  securityLevel: 'strict',
  theme: 'neutral',
  htmlLabels: false,
  suppressErrorRendering: true,
  flowchart: { htmlLabels: false },
});

markdown.core.ruler.push('source_lines', ({ tokens }) => {
  for (const token of tokens) {
    if (token.map && token.nesting >= 0 && token.type !== 'inline' && token.type !== 'fence') {
      token.attrSet('data-line', String(token.map[0]));
      token.attrSet('data-end', String(token.map[1]));
    }
  }
});

const renderFence = markdown.renderer.rules.fence;
markdown.renderer.rules.fence = (tokens, index, options, env, render) => {
  const token = tokens[index];
  const info = token.info.trim().split(/\s+/)[0].toLowerCase();
  const [start, end] = token.map;
  if (info === 'mermaid' || info === 'mmd') {
    const number = env.blocks.length;
    env.blocks.push({ source: token.content, code: token.content.replace(/\n$/, ''), start: start + 1, end });
    return `<div class="diagram" data-diagram="${number}" data-line="${start}" data-end="${end}"></div>`;
  }
  return renderFence(tokens, index, options, env, render)
    .replace('<pre>', `<pre data-line="${start}" data-end="${end}">`);
};

function appendLines() {
  if (sourcePane.childElementCount) return;
  const fragment = document.createDocumentFragment();
  lines.forEach((text, index) => {
    const row = document.createElement('button');
    row.type = 'button';
    row.dataset.line = index;
    row.hidden = boardSnapshot.test(text);
    const number = document.createElement('span');
    number.className = 'line-number';
    number.textContent = index + 1;
    const value = document.createElement('span');
    value.className = 'line-text';
    value.textContent = text || '\u00a0';
    row.append(number, value);
    fragment.append(row);
  });
  sourcePane.append(fragment);
}

function outline(svg, groups) {
  const matrix = svg.getScreenCTM();
  if (!matrix) return;
  const inverse = matrix.inverse();
  for (const group of groups) {
    const points = [];
    for (const element of group) {
      const box = element.getBoundingClientRect();
      if (!box.width && !box.height) continue;
      for (const [x, y] of [[box.left, box.top], [box.right, box.bottom]]) {
        points.push(new DOMPoint(x, y).matrixTransform(inverse));
      }
    }
    if (!points.length) continue;
    const left = Math.min(...points.map(point => point.x));
    const top = Math.min(...points.map(point => point.y));
    const right = Math.max(...points.map(point => point.x));
    const bottom = Math.max(...points.map(point => point.y));
    const marker = document.createElementNS(svgNS, 'rect');
    marker.classList.add('sync-indicator');
    marker.setAttribute('x', left - 4);
    marker.setAttribute('y', top - 4);
    marker.setAttribute('width', right - left + 8);
    marker.setAttribute('height', bottom - top + 8);
    svg.append(marker);
  }
}

function showLine(index, origin, clicked = null) {
  line = index;
  selectedSource?.classList.remove('active');
  selectedPreview?.classList.remove('active');
  article.querySelectorAll('.sync-indicator').forEach(mark => mark.remove());
  selectedSource = sourcePane.children[index];
  selectedSource?.classList.add('active');
  if (origin !== 'source' && mode !== 'preview') {
    selectedSource?.scrollIntoView({ block: 'nearest' });
  }

  selectedPreview = null;
  if (mode === 'source') return;
  const block = blocks.find(candidate => candidate.start <= index && index < candidate.end);
  if (block?.mapping) {
    const groups = clicked?.hl ?? block.mapping.forLine(index - block.start, lines[index]).entries
      .flatMap(entry => entry.hl);
    if (groups.length) {
      outline(block.svg, groups);
      if (origin !== 'preview') (groups[0][0] || block.element).scrollIntoView({ block: 'nearest' });
      return;
    }
  }
  const covering = [...article.querySelectorAll('[data-line]')].filter(element =>
    Number(element.dataset.line) <= index && Number(element.dataset.end) > index);
  selectedPreview = covering.at(-1) || block?.element;
  selectedPreview?.classList.add('active');
  if (origin !== 'preview') selectedPreview?.scrollIntoView({ block: 'nearest' });
}

sourcePane.addEventListener('click', event => {
  const row = event.target.closest('button[data-line]');
  if (row) showLine(Number(row.dataset.line), 'source');
});

article.addEventListener('click', event => {
  event.preventDefault();
  const diagram = event.target.closest('[data-diagram]');
  if (diagramSelection) {
    if (diagram) {
      const block = blocks[Number(diagram.dataset.diagram)];
      if (block?.picker) setDiagramSelected(block, block.picker.getAttribute('aria-pressed') !== 'true');
    }
    return;
  }
  if (diagram) {
    const block = blocks[Number(diagram.dataset.diagram)];
    const entry = block?.mapping?.hit(event.target, block.svg);
    if (entry) {
      const index = block.start + entry.line;
      showLine(index, 'preview', entry);
      window.InkboardEditor?.selectSourceLine(revision, index);
      return;
    }
  }
  const element = event.target.closest('[data-line]');
  if (element) {
    const index = Number(element.dataset.line);
    showLine(index, 'preview');
    window.InkboardEditor?.selectSourceLine(revision, index);
  }
});

function setMode(next) {
  if (!['source', 'split', 'preview'].includes(next)) return;
  mode = next;
  document.body.dataset.mode = next;
  if (next !== 'preview') appendLines();
  if (line >= 0) showLine(line, 'mode');
}

async function renderDiagram(block, renderError, thumbnail) {
  const id = 'diagram-' + ++diagramId;
  const code = block.code.split('\n').map(line => boardSnapshot.test(line) ? '' : line).join('\n');
  try {
    const { svg } = await mermaid.render(id, code);
    block.element.innerHTML = svg;
    block.svg = block.element.querySelector('svg');
    // Mermaid leaves escaped punctuation as literal entities in SVG edge labels.
    for (const label of block.svg.querySelectorAll('.edgeLabel text')) {
      const walker = document.createTreeWalker(label, NodeFilter.SHOW_TEXT);
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        node.data = node.data.replace(/&#(34|35|38|60|62|96);/g, (_, value) => String.fromCharCode(Number(value)));
      }
    }
    if (!thumbnail) {
      const diagram = await mermaid.mermaidAPI.getDiagramFromText(code).catch(() => null);
      block.mapping = buildSyncMap(block.svg, code, diagram);
      try {
        block.flowchart = readFlowchart(diagram, code);
      } catch {
        block.flowchart = null;
      }
    }
  } catch (failure) {
    document.getElementById('d' + id)?.remove();
    document.getElementById(id)?.remove();
    const summary = document.createElement('pre');
    summary.textContent = renderError;
    const related = errorLine(code, failure);
    if (related >= 0) {
      summary.dataset.line = block.start + related;
      summary.dataset.end = block.start + related + 1;
      summary.textContent += '\n' + code.split('\n')[related];
    }
    block.element.replaceChildren(summary);
  }
}

function setDiagramSelected(block, selected) {
  block.picker.setAttribute('aria-pressed', String(selected));
  block.element.classList.toggle('diagram-selected', selected);
}

window.inkboard = {
  ready: false,
  mode: setMode,
  beginDiagramSelection(label) {
    if (!this.ready) return -1;
    if (!blocks.length || diagramSelection) return 0;
    diagramSelection = { previousMode: mode };
    document.body.dataset.diagramSelection = 'true';
    setMode('preview');
    blocks.forEach((block, index) => {
      const picker = document.createElement('button');
      picker.type = 'button';
      picker.className = 'diagram-picker';
      picker.textContent = label + ' ' + (index + 1);
      block.picker = picker;
      setDiagramSelected(block, false);
      block.element.prepend(picker);
    });
    return blocks.length;
  },
  selectAllDiagrams() {
    if (diagramSelection) blocks.forEach(block => setDiagramSelected(block, true));
  },
  selectedDiagrams(nativeElements = false) {
    if (!diagramSelection) return [];
    return blocks.flatMap((block, index) => {
      if (block.picker?.getAttribute('aria-pressed') !== 'true') return [];
      const selected = { number: index + 1, source: block.source };
      if (nativeElements && !block.source.split(/\r?\n/).some(line => boardSnapshot.test(line))) {
        try {
          selected.flowchart = layoutFlowchart(block.flowchart, block.svg);
        } catch {
          selected.flowchart = null;
        }
      }
      return [selected];
    });
  },
  endDiagramSelection() {
    if (!diagramSelection) return;
    for (const block of blocks) {
      setDiagramSelected(block, false);
      block.picker.remove();
      block.picker = null;
    }
    const { previousMode } = diagramSelection;
    diagramSelection = null;
    delete document.body.dataset.diagramSelection;
    setMode(previousMode);
  },
  highlightSourceLine(documentRevision, index) {
    if (documentRevision === revision && Number.isInteger(index) && index >= 0 && index < lines.length) {
      showLine(index, 'source');
    }
  },
  async open(text, language, renderError, thumbnail, initialMode, rawMermaid, documentRevision, initialLine = -1) {
    const current = ++documentId;
    revision = documentRevision;
    this.ready = false;
    diagramSelection = null;
    delete document.body.dataset.diagramSelection;
    document.documentElement.lang = language;
    document.body.classList.toggle('thumbnail', thumbnail);
    line = initialLine;
    selectedSource = selectedPreview = null;
    sourcePane.replaceChildren();
    lines = text.replace(/\r\n?/g, '\n').split('\n');
    document.body.classList.toggle('raw-mermaid', rawMermaid);
    if (rawMermaid) {
      const diagram = document.createElement('div');
      diagram.className = 'diagram';
      diagram.dataset.diagram = 0;
      article.replaceChildren(diagram);
      blocks = text.trim()
        ? [{ source: text, code: lines.join('\n'), start: 0, end: lines.length, element: diagram }] : [];
    } else {
      const env = { blocks: [] };
      article.innerHTML = markdown.render(text, env);
      blocks = env.blocks;
    }
    setMode(initialMode);
    for (const [index, block] of blocks.entries()) {
      block.element ??= article.querySelector(`[data-diagram="${index}"]`);
      if (thumbnail && block.element.offsetTop > previewPane.clientHeight) break;
      await renderDiagram(block, renderError, thumbnail);
      if (current !== documentId) return;
    }
    if (line >= 0) showLine(line, 'mode');
    this.ready = true;
  },
};
