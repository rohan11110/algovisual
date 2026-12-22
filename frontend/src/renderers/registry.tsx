// One entry per kind of view. A renderer only gets a model (src/engine/types.ts): it knows nothing
// about Java, traces or how the view was chosen. To add a view, add its kind, a model and an entry.

import type { ReactNode } from 'react';
import type { Mark, Model, ViewKind } from '../engine/types';
import { Chain } from './Chain';
import { Entries } from './Entries';
import { Graph } from './Graph';
import { Sequence } from './Sequence';
import { Tables } from './Tables';
import { Tree } from './Tree';

export interface Renderer {
  name: string;
  /** What the marks mean in this view, in the order shown. */
  legend: Partial<Record<Mark, string>>;
}

const CELLS: Renderer['legend'] = { changed: 'just written', read: 'just read' };

export const REGISTRY: Record<ViewKind, Renderer> = {
  array: { name: 'Array', legend: { window: 'in the window', ...CELLS } },
  text: { name: 'String', legend: { window: 'in the window', read: 'just read', changed: 'just added' } },
  matrix: { name: 'Matrix', legend: CELLS },
  dp: { name: 'DP table', legend: { ...CELLS, filled: 'filled in' } },
  grid: { name: 'Grid traversal', legend: { current: 'cell looked at', path: 'open calls', waiting: 'waiting', visited: 'visited', changed: 'just written', read: 'just read' } },
  graph: { name: 'Graph', legend: { current: 'current node', read: 'neighbour looked at', path: 'open calls', waiting: 'waiting', visited: 'visited' } },
  tree: { name: 'Tree', legend: { current: 'in use now', path: 'open calls', visited: 'visited', changed: 'just changed' } },
  recursion: { name: 'Recursion tree', legend: { current: 'running', path: 'waiting for a call', visited: 'returned' } },
  linkedList: { name: 'Linked list', legend: { current: 'held by a variable', changed: 'link just changed' } },
  list: { name: 'List', legend: { changed: 'just added' } },
  stack: { name: 'Stack', legend: { changed: 'just pushed' } },
  queue: { name: 'Queue', legend: { changed: 'just added' } },
  heap: { name: 'Heap', legend: CELLS },
  unionFind: { name: 'Union-Find', legend: { current: 'climbing to its root', path: 'open calls', changed: 'link just changed', read: 'just read' } },
  segmentTree: { name: 'Segment tree', legend: { current: 'running call', path: 'open calls', ...CELLS } },
  fenwick: { name: 'Fenwick tree', legend: CELLS },
  bits: { name: 'Bits', legend: { filled: '1', changed: 'just flipped' } },
  map: { name: 'Hash map', legend: { changed: 'just stored', read: 'just looked up' } },
  set: { name: 'Set', legend: { changed: 'just added', read: 'just found' } },
};

export function renderModel(model: Model): ReactNode {
  switch (model.type) {
    case 'tables':
      return <Tables model={model} />;
    case 'graph':
      return <Graph model={model} />;
    case 'tree':
      return <Tree model={model} />;
    case 'sequence':
      return <Sequence model={model} />;
    case 'chain':
      return <Chain model={model} />;
    case 'entries':
      return <Entries model={model} />;
  }
}
