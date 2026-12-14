// Trace format version 1. See backend-java/docs/trace-format.md.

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
