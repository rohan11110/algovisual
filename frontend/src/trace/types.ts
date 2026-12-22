// Trace format version 4. See backend-java/docs/trace-format.md.

export type RunStatus =
  | 'queued'
  | 'running'
  | 'completed'
  | 'compile_error'
  | 'runtime_error'
  | 'timeout'
  | 'limit_exceeded'
  | 'internal_error';

export type Value =
  | null
  | number
  | boolean
  | string
  | { ref: string }
  | { char: string }
  | { long: string }
  | { double: string }
  | { float: string }
  | { enum: string; name: string };

export interface CompileError {
  line: number;
  column: number;
  message: string;
}

export type TraceEvent =
  | { seq: number; type: 'call'; frame: string; method: string; depth: number; args?: Record<string, Value>; this?: Value }
  | { seq: number; type: 'line'; frame: string; line: number }
  | { seq: number; type: 'local'; frame: string; name: string; value: Value }
  | { seq: number; type: 'return'; frame: string; value?: Value; threw?: boolean }
  | { seq: number; type: 'exception'; frame: string; class: string; message: string | null }
  | NewEvent
  | { seq: number; type: 'arrayWrite'; id: string; index: number; old: Value; value: Value }
  | { seq: number; type: 'fieldWrite'; id: string; class: string; field: string; old: Value; value: Value }
  | { seq: number; type: 'staticWrite'; class: string; field: string; old: Value; value: Value }
  | { seq: number; type: 'collectionChange'; id: string; old: Value[] | [Value, Value][]; value: Value[] | [Value, Value][] }
  | { seq: number; type: 'textChange'; id: string; old: string; value: string }
  | { seq: number; type: 'op'; id: string; method: string; args: Value[]; result: Value }
  | { seq: number; type: 'reads'; cells: [string, number][] }
  | { seq: number; type: 'output'; text: string };

export type ObjectKind =
  | 'array'
  | 'object'
  | 'list'
  | 'set'
  | 'deque'
  | 'queue'
  | 'collection'
  | 'map'
  | 'text'
  | 'lambda'
  | 'opaque';

export interface NewEvent {
  seq: number;
  type: 'new';
  id: string;
  kind: ObjectKind;
  class: string;
  length?: number;
  size?: number;
  values?: Value[];
  entries?: [Value, Value][];
  fields?: Record<string, Value>;
  value?: string;
  truncated?: boolean;
}

export interface RunResult {
  version: number;
  status: RunStatus;
  truncated: boolean;
  limit: string | null;
  exitCode: number | null;
  stdout: string;
  stderr: string;
  compileErrors: CompileError[];
  error: { type: string; message: string | null } | null;
  events: TraceEvent[];
  warnings: string[];
  timing: { compileMs: number; runMs: number };
  /** What static analysis found in the source; null if it was not available. */
  analysis?: CodeAnalysis | null;
  /** For a counting run: steps done from each line of main that finished. */
  counts?: { line: number; steps: number }[];
}

export type Shape =
  | 'scalar' | 'text' | 'array' | 'array2d' | 'arrayNd' | 'list' | 'nestedList' | 'linkedList' | 'stack' | 'queue'
  | 'deque' | 'heap' | 'map' | 'set' | 'node' | 'object';

export type FactKind =
  | 'recurrence' | 'memo' | 'neighbours' | 'adjacency' | 'edgeList' | 'visited' | 'heapIndex' | 'halving' | 'swap' | 'compare'
  | 'window' | 'characters' | 'parentLink' | 'childPair' | 'nodeRange' | 'lowbit' | 'bits';

/** How the code uses a variable. What `vars` holds depends on the kind: see trace-format.md. */
export interface Fact {
  kind: FactKind;
  line: number;
  text: string;
  vars: string[];
}

export interface VariableInfo {
  scope: string;
  name: string;
  type: string;
  shape: Shape;
  line: number;
  indexes: string[][];
  facts: Fact[];
}

export interface TypeInfo {
  name: string;
  line: number;
  fields: { name: string; type: string; link: 'one' | 'many' | null }[];
}

export interface MethodInfo {
  name: string;
  startLine: number;
  endLine: number;
  params: string[];
  selfCalls: number;
  callInLoop: boolean;
  mutual: boolean;
}

export interface LoopInfo {
  kind: string;
  startLine: number;
  endLine: number;
  bodyLine: number;
  text: string;
}

export interface BranchInfo {
  line: number;
  text: string;
  thenStart: number;
  thenEnd: number;
  elseStart: number;
  elseEnd: number;
}

export interface CodeAnalysis {
  types: TypeInfo[];
  methods: MethodInfo[];
  variables: VariableInfo[];
  loops: LoopInfo[];
  branches: BranchInfo[];
}

export interface RunView {
  id: string;
  status: RunStatus;
  createdAt: string;
  finishedAt: string | null;
  result: RunResult | null;
}

export function isRef(v: Value): v is { ref: string } {
  return typeof v === 'object' && v !== null && 'ref' in v;
}
