import { isRef, type ObjectKind, type TraceEvent, type Value } from './types';

export interface HeapObject {
  id: string;
  kind: ObjectKind;
  className: string;
  /** Object fields, in declaration order. */
  fields: Map<string, Value>;
  /** Array elements or collection contents. */
  values: Value[];
  /** Map entries. */
  entries: [Value, Value][];
  text: string;
  length: number;
  truncated: boolean;
}

export interface Frame {
  id: string;
  method: string;
  depth: number;
  line: number;
  locals: Map<string, Value>;
}

/**
 * The locals worth drawing: compiler temporaries ($...) are dropped, and so is `this` when it
 * points to an object with no fields (a LeetCode Solution), which would only add an arrow per frame.
 */
export function visibleLocals(frame: Frame, state: ProgramState): [string, Value][] {
  return [...frame.locals].filter(([name, v]) => {
    if (name.startsWith('$')) return false;
    if (name !== 'this' || !isRef(v)) return true;
    const obj = state.heap.get(v.ref);
    return !obj || obj.kind !== 'object' || obj.fields.size > 0;
  });
}

export interface ProgramState {
  heap: Map<string, HeapObject>;
  statics: Map<string, Value>;
  stack: Frame[];
  output: string;
}

/** What one step changed, for highlighting. Keys: frame:name, obj:slot, Class.field. */
export interface StepChanges {
  locals: Set<string>;
  slots: Set<string>;
  objects: Set<string>;
  statics: Set<string>;
  frames: Set<string>;
  notes: string[];
}

export interface Step {
  /** Index into events of this step's line event, or the last event for the final step. */
  eventIndex: number;
  /** The line about to run (null for the final step). */
  line: number | null;
  method: string | null;
}

export function emptyState(): ProgramState {
  return { heap: new Map(), statics: new Map(), stack: [], output: '' };
}

function emptyChanges(): StepChanges {
  return { locals: new Set(), slots: new Set(), objects: new Set(), statics: new Set(), frames: new Set(), notes: [] };
}

/**
 * A step is a line event: the line about to run. The events after it, up to the next line event,
 * are that line's effects. One extra final step shows the state after the last event.
 */
export function buildSteps(events: TraceEvent[]): Step[] {
  const methods = new Map<string, string>();
  const steps: Step[] = [];
  events.forEach((e, i) => {
    if (e.type === 'call') methods.set(e.frame, e.method);
    if (e.type === 'line') steps.push({ eventIndex: i, line: e.line, method: methods.get(e.frame) ?? null });
  });
  if (events.length > 0 && (steps.length === 0 || steps[steps.length - 1].eventIndex < events.length - 1)) {
    steps.push({ eventIndex: events.length - 1, line: null, method: null });
  }
  return steps;
}

export function shortClass(name: string): string {
  const simple = name.slice(name.lastIndexOf('.') + 1);
  return simple.slice(simple.lastIndexOf('$') + 1);
}

export function shortMethod(method: string): string {
  const dot = method.lastIndexOf('.');
  const cls = shortClass(method.slice(0, dot));
  const name = method.slice(dot + 1);
  if (name === '<init>') return `new ${cls}`;
  if (name === '<clinit>') return `${cls} (static init)`;
  if (name.startsWith('lambda$')) return `${cls} lambda`;
  return `${cls}.${name}`;
}

/** Applies one event to the state, recording what changed. */
export function apply(state: ProgramState, e: TraceEvent, changes: StepChanges = emptyChanges()): void {
  switch (e.type) {
    case 'call': {
      const locals = new Map<string, Value>();
      if (e.this !== undefined) locals.set('this', e.this);
      for (const [k, v] of Object.entries(e.args ?? {})) locals.set(k, v);
      state.stack.push({ id: e.frame, method: e.method, depth: e.depth, line: -1, locals });
      changes.frames.add(e.frame);
      break;
    }
    case 'line': {
      const f = findFrame(state, e.frame);
      if (f) f.line = e.line;
      break;
    }
    case 'local': {
      const f = findFrame(state, e.frame);
      if (f) {
        f.locals.set(e.name, e.value);
        changes.locals.add(`${e.frame}:${e.name}`);
      }
      break;
    }
    case 'return': {
      const idx = state.stack.findIndex((f) => f.id === e.frame);
      if (idx >= 0) {
        const f = state.stack[idx];
        if (e.threw) changes.notes.push(`${shortMethod(f.method)} ended with an exception`);
        else if (!f.method.endsWith('<init>') && !f.method.endsWith('<clinit>') && e.value !== null && e.value !== undefined) {
          changes.notes.push(`${shortMethod(f.method)} returned ${describe(state, e.value)}`);
        }
        state.stack.length = idx;
      }
      break;
    }
    case 'exception':
      changes.notes.push(`${shortClass(e.class)}${e.message ? `: ${e.message}` : ''}`);
      break;
    case 'new': {
      state.heap.set(e.id, {
        id: e.id,
        kind: e.kind,
        className: e.class,
        fields: new Map(Object.entries(e.fields ?? {})),
        values: [...(e.values ?? [])],
        entries: [...(e.entries ?? [])],
        text: e.value ?? '',
        length: e.length ?? e.size ?? 0,
        truncated: e.truncated ?? false,
      });
      changes.objects.add(e.id);
      break;
    }
    case 'arrayWrite': {
      const o = state.heap.get(e.id);
      if (o && e.index < o.values.length) o.values[e.index] = e.value;
      changes.slots.add(`${e.id}:${e.index}`);
      break;
    }
    case 'fieldWrite': {
      state.heap.get(e.id)?.fields.set(e.field, e.value);
      changes.slots.add(`${e.id}:${e.field}`);
      break;
    }
    case 'staticWrite': {
      const key = `${e.class}.${e.field}`;
      state.statics.set(key, e.value);
      changes.statics.add(key);
      break;
    }
    case 'collectionChange': {
      const o = state.heap.get(e.id);
      if (o) {
        if (o.kind === 'map') o.entries = e.value as [Value, Value][];
        else o.values = e.value as Value[];
        o.length = e.value.length;
      }
      changes.objects.add(e.id);
      break;
    }
    case 'textChange': {
      const o = state.heap.get(e.id);
      if (o) o.text = e.value;
      changes.objects.add(e.id);
      break;
    }
    case 'output':
      state.output += e.text;
      break;
  }
}

function findFrame(state: ProgramState, id: string): Frame | undefined {
  for (let i = state.stack.length - 1; i >= 0; i--) if (state.stack[i].id === id) return state.stack[i];
  return undefined;
}

/**
 * State at a step: every event up to and including the step's line event. Changes are the events
 * since the previous step's line event, i.e. the effects of the line that just ran.
 */
export function stateAt(events: TraceEvent[], steps: Step[], stepIndex: number): { state: ProgramState; changes: StepChanges } {
  const state = emptyState();
  const step = steps[stepIndex];
  if (!step) return { state, changes: emptyChanges() };
  const prevEnd = stepIndex > 0 ? steps[stepIndex - 1].eventIndex : -1;
  let changes = emptyChanges();
  for (let i = 0; i <= step.eventIndex; i++) {
    if (i === prevEnd + 1) changes = emptyChanges();
    apply(state, events[i], changes);
  }
  return { state, changes };
}

/** A value for a sentence: references are named by the object's type. */
export function describe(state: ProgramState, v: Value): string {
  if (isRef(v)) {
    const o = state.heap.get(v.ref);
    return o ? `a ${shortClass(o.className)}` : 'an object';
  }
  return formatValue(v);
}

export function formatValue(v: Value): string {
  if (v === null) return 'null';
  if (typeof v === 'string') return JSON.stringify(v);
  if (typeof v !== 'object') return String(v);
  if ('ref' in v) return `→${v.ref}`;
  if ('char' in v) return `'${v.char}'`;
  if ('long' in v) return v.long;
  if ('double' in v) return v.double;
  if ('float' in v) return v.float;
  if ('enum' in v) return `${shortClass(v.enum)}.${v.name}`;
  return '?';
}
