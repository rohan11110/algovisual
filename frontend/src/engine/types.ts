// The contract between the parts of the visualization engine. Nothing here, in the classifier's
// output or in the models depends on Java: another language needs its own adapter (see ./java) that
// produces the same things.

import type { Value } from '../trace/types';

/** What kind of picture a structure gets. Each has one renderer in src/renderers/registry.tsx. */
export type ViewKind =
  | 'array'
  | 'text'
  | 'matrix'
  | 'dp'
  | 'grid'
  | 'graph'
  | 'tree'
  | 'recursion'
  | 'linkedList'
  | 'list'
  | 'stack'
  | 'queue'
  | 'heap'
  | 'unionFind'
  | 'segmentTree'
  | 'fenwick'
  | 'bits'
  | 'map'
  | 'set';

// ---------------------------------------------------------------------------------------------
// Standard events

export type Operation =
  | 'declare'
  | 'assign'
  | 'create'
  | 'read'
  | 'write'
  | 'insert'
  | 'remove'
  | 'peek'
  | 'lookup'
  | 'clear'
  | 'link'
  | 'change'
  | 'call'
  | 'return'
  | 'throw'
  | 'loop'
  | 'branch'
  | 'output';

/** One thing the program did. Every one comes from a recorded trace event, never from a guess. */
export interface VizEvent {
  /** Unique and increasing within a run. */
  id: number;
  /** The execution step it belongs to. */
  step: number;
  /** The source line that did it, or null outside any line (for example the call to main). */
  line: number | null;
  op: Operation;
  /** The variable or part of a structure, as the program names it: "total", "t[2][1]", "queue". */
  target: string;
  /** The object involved, where there is one. */
  object?: string;
  slot?: number | string;
  /** State before, where the operation replaced something. */
  before?: Value;
  after?: Value;
  explanation: string;
}

/** Which end of a sequence, or what else, an operation on a collection touches. */
export interface CollectionOp {
  op: 'insert' | 'remove' | 'peek' | 'lookup' | 'write' | 'clear';
  at: 'front' | 'back' | 'key' | 'index' | 'all';
}

// ---------------------------------------------------------------------------------------------
// Classification

/** Where a structure's part-time roles are found: the variables of one method. */
export interface Roles {
  /** The method whose locals hold the variables below. */
  scope: string;
  /** graph: the current node and its neighbour. grid: the row and the column. */
  first: string;
  second: string;
  /** graph: position of the neighbour inside a bucket entry such as [node, weight]; null if the entry is the node. */
  entry: number | null;
  /** Names of the collections nodes or cells wait in. */
  waiting: string[];
  /** graph: looked up as [first][second] rather than as a list of neighbours. */
  matrix: boolean;
}

export interface TextVariable {
  /** The method it is local to, or the class it is a field of. */
  scope: string;
  name: string;
  /** Variables that hold a position in it. */
  pointers: string[];
  /** Loops over its characters that have no position variable: where they are, and the loop's variable. */
  loops: { line: number; name: string }[];
}

/** The parameters of a method that takes a node and the range lo..hi it covers; hi is not part of an open range. */
export interface Span {
  method: string;
  node: string;
  lo: string;
  hi: string;
  open: boolean;
}

export interface View {
  id: string;
  kind: ViewKind;
  title: string;
  /** Objects drawn. For tree and linkedList: empty, and `nodeClass` says which objects belong. */
  targets: string[];
  confidence: number;
  /** Why this picture was chosen, most important first. */
  reasons: string[];
  /** Variables that point into the structure by index, per dimension. */
  pointers: string[][];
  roles?: Roles;
  /** Objects that mark nodes or cells as visited. */
  visited?: string[];
  nodeClass?: string;
  /** Link fields followed to draw node structures. */
  links?: string[];
  /** A link field that points back along another one (previous, parent): not followed. */
  back?: string | null;
  /** Recursive methods drawn by a recursion tree. */
  methods?: string[];
  /** text, bits: the variables drawn. A text or number is a value, not an object, so it is followed by name. */
  variables?: TextVariable[];
  /** Windows: the positions from the value of `first` to that of `last`, both included. */
  ranges?: { of: string; first: string; last: string }[];
  /** unionFind: variables that climb from a node to its root. */
  climbers?: string[];
  /** segmentTree, fenwick: the position of the first node: 0, or 1 when position 0 is not used. */
  base?: 0 | 1;
  /** segmentTree: methods whose calls say which part of the sequence a node stands for. */
  spans?: Span[];
  /** stack: which end of the stored sequence is the top. */
  top?: 'front' | 'back';
}

export interface Classification {
  /** Best first. */
  views: View[];
  /** The view to open with, or null when nothing is certain enough: show the memory view. */
  primary: string | null;
}

// ---------------------------------------------------------------------------------------------
// Models: all a renderer gets to see for one step

export type Mark = 'changed' | 'read' | 'current' | 'visited' | 'waiting' | 'path' | 'filled' | 'window';

export interface Cell {
  text: string;
  marks: Mark[];
}

export interface TableModel {
  type: 'table';
  name: string;
  rows: Cell[][];
  /** Labels of variables that point at a row or a column. */
  rowPointers: Record<number, string[]>;
  colPointers: Record<number, string[]>;
  /** Headings used instead of the numbers 0, 1, 2… */
  rowNames?: string[];
  colNames?: string[];
  /** Draw as one row of cells with indexes above. */
  flat: boolean;
  /** Colour cells by value: for maps made of a few different values. */
  tint: boolean;
  /** One sentence about this step, such as which cells a value came from. */
  caption: string | null;
  clipped: boolean;
}

export interface TablesModel {
  type: 'tables';
  tables: TableModel[];
}

export interface GraphModel {
  type: 'graph';
  nodes: { id: string; label: string; x: number; y: number; marks: Mark[] }[];
  edges: { from: string; to: string; label: string | null; marks: Mark[] }[];
  directed: boolean;
  waiting: string[];
  width: number;
  height: number;
  caption: string | null;
}

export interface TreeNodeModel {
  id: string;
  label: string;
  /** Text under the node: a return value, an index. */
  note: string | null;
  parent: string | null;
  /** The edge from the parent: "left", "0", "c". */
  edge: string | null;
  x: number;
  y: number;
  width: number;
  marks: Mark[];
  /** Variables that point at it. */
  pointers: string[];
}

export interface TreeModel {
  type: 'tree';
  nodes: TreeNodeModel[];
  width: number;
  height: number;
  caption: string | null;
  clipped: boolean;
}

export interface SequenceModel {
  type: 'sequence';
  layout: 'stack' | 'queue' | 'row';
  items: { name: string; cells: Cell[]; note: string | null }[];
}

export interface ChainModel {
  type: 'chain';
  chains: {
    nodes: { id: string; label: string; marks: Mark[]; pointers: string[] }[];
    /** What the last node points to: nothing, a node earlier in the chain, or one in a chain already drawn. */
    end: { kind: 'null' | 'cycle' | 'join'; label: string };
    double: boolean;
  }[];
}

export interface EntriesModel {
  type: 'entries';
  maps: { name: string; entries: { key: string; value: string; marks: Mark[] }[]; missing: string | null }[];
}

export type Model = TablesModel | GraphModel | TreeModel | SequenceModel | ChainModel | EntriesModel;
