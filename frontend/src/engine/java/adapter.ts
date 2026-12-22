// The only part of the engine that knows Java: the names of its collection classes and methods, and
// how a trace of a Java run becomes standard events.

import { apply, emptyState, shortClass, shortMethod, type HeapObject, type ProgramState, type Step, type StepChanges } from '../../trace/replay';
import { isRef, type BranchInfo, type CodeAnalysis, type LoopInfo, type TraceEvent, type Value } from '../../trace/types';
import { inline, label, named, nameOf, scopeOf } from '../naming';
import type { CollectionOp, Operation, VizEvent } from '../types';

const OPS: Record<string, CollectionOp> = {
  add: { op: 'insert', at: 'back' }, addLast: { op: 'insert', at: 'back' }, offer: { op: 'insert', at: 'back' },
  offerLast: { op: 'insert', at: 'back' }, addAll: { op: 'insert', at: 'back' },
  addFirst: { op: 'insert', at: 'front' }, offerFirst: { op: 'insert', at: 'front' }, push: { op: 'insert', at: 'front' },
  poll: { op: 'remove', at: 'front' }, pollFirst: { op: 'remove', at: 'front' }, removeFirst: { op: 'remove', at: 'front' },
  pop: { op: 'remove', at: 'front' }, pollLast: { op: 'remove', at: 'back' }, removeLast: { op: 'remove', at: 'back' },
  peek: { op: 'peek', at: 'front' }, peekFirst: { op: 'peek', at: 'front' }, element: { op: 'peek', at: 'front' },
  getFirst: { op: 'peek', at: 'front' }, peekLast: { op: 'peek', at: 'back' }, getLast: { op: 'peek', at: 'back' },
  first: { op: 'peek', at: 'front' }, last: { op: 'peek', at: 'back' }, firstKey: { op: 'peek', at: 'front' }, lastKey: { op: 'peek', at: 'back' },
  get: { op: 'lookup', at: 'index' }, set: { op: 'write', at: 'index' }, contains: { op: 'lookup', at: 'key' }, clear: { op: 'clear', at: 'all' },
};

const MAP_OPS: Record<string, CollectionOp> = {
  put: { op: 'insert', at: 'key' }, putIfAbsent: { op: 'insert', at: 'key' }, merge: { op: 'insert', at: 'key' },
  computeIfAbsent: { op: 'insert', at: 'key' }, remove: { op: 'remove', at: 'key' }, clear: { op: 'clear', at: 'all' },
};

/** What a collection method does, in terms any language shares. */
export function collectionOp(method: string, args: Value[], target: HeapObject): CollectionOp {
  if (target.kind === 'map') return MAP_OPS[method] ?? { op: 'lookup', at: 'key' };
  if (target.kind === 'set') {
    if (method === 'add') return { op: 'insert', at: 'key' };
    if (method === 'remove') return { op: 'remove', at: 'key' };
    return OPS[method] ?? { op: 'lookup', at: 'key' };
  }
  const isStackClass = shortClass(target.className) === 'Stack';
  if (isStackClass && (method === 'push' || method === 'pop' || method === 'peek')) return { ...OPS[method], at: 'back' };
  if (method === 'remove') {
    if (args.length === 0) return { op: 'remove', at: 'front' };
    // remove(size - 1), seen after the fact: the index is now the length.
    return { op: 'remove', at: target.kind === 'list' && args[0] === target.values.length ? 'back' : 'index' };
  }
  if (method === 'add' && args.length === 2) return { op: 'insert', at: args[0] === 0 ? 'front' : 'index' };
  return OPS[method] ?? { op: 'lookup', at: 'index' };
}

/** A sequence the language keeps in heap order (Java's PriorityQueue). */
export const isHeapClass = (o: HeapObject) => /(^|\.)Priority(Blocking)?Queue$/.test(o.className);
export const isLinkedClass = (o: HeapObject) => o.className === 'java.util.LinkedList';

// ---------------------------------------------------------------------------------------------
// Loops and branches: which way the run went is read from the order of the lines that ran.

interface FrameTrack {
  line: number;
  iterations: Map<LoopInfo, number>;
}

const inside = (line: number, from: number, to: number) => line >= from && line <= to;

class ControlFlow {
  private frames = new Map<string, FrameTrack>();
  private byBody = new Map<number, LoopInfo[]>();
  private branches = new Map<number, BranchInfo[]>();
  private loops: LoopInfo[];

  constructor(analysis: CodeAnalysis | null | undefined) {
    this.loops = analysis?.loops ?? [];
    for (const l of this.loops) {
      // A body on the loop's own line gives no line event of its own, so its rounds cannot be counted.
      if (l.bodyLine > 0 && l.bodyLine !== l.startLine) this.byBody.set(l.bodyLine, [...(this.byBody.get(l.bodyLine) ?? []), l]);
    }
    for (const b of analysis?.branches ?? []) this.branches.set(b.line, [...(this.branches.get(b.line) ?? []), b]);
  }

  /** The frame moves to a line: what that says about the line before it. */
  move(frame: string, line: number): { branch?: { info: BranchInfo; taken: boolean | null }; loop?: { info: LoopInfo; round: number } } {
    const f = this.frames.get(frame) ?? { line: 0, iterations: new Map() };
    this.frames.set(frame, f);
    const from = f.line;
    f.line = line;
    const out: ReturnType<ControlFlow['move']> = {};

    const here = this.branches.get(from);
    if (here?.length === 1) {
      const b = here[0];
      let taken: boolean | null = null;
      if (b.thenStart !== b.line) {
        if (b.thenStart > 0 && inside(line, b.thenStart, b.thenEnd)) taken = true;
        else if (b.thenStart > 0) taken = false;
      }
      out.branch = { info: b, taken };
    }
    for (const l of this.byBody.get(line) ?? []) {
      // When the body starts with another loop, its header runs once per inner round: not a new round of this one.
      const first = this.loops.find((x) => x !== l && x.startLine === line);
      if (first && inside(from, first.startLine, first.endLine) && from !== 0) continue;
      const round = inside(from, l.startLine, l.endLine) ? (f.iterations.get(l) ?? 0) + 1 : 1;
      // Entering from the header for the first time: the header was reached from outside the loop.
      f.iterations.set(l, round);
      out.loop = { info: l, round };
    }
    // Leaving a loop forgets its count.
    for (const l of f.iterations.keys()) if (!inside(line, l.startLine, l.endLine)) f.iterations.delete(l);
    return out;
  }

  drop(frame: string) {
    this.frames.delete(frame);
  }
}

// ---------------------------------------------------------------------------------------------
// Standard events

const SENTENCE: Record<string, (what: string, name: string, result: string) => string> = {
  'insert front': (w, n) => `Adds ${w} to the front of ${n}`,
  'insert back': (w, n) => `Adds ${w} to the end of ${n}`,
  'insert index': (w, n) => `Inserts ${w} into ${n}`,
  'insert all': (w, n) => `Adds ${w} to ${n}`,
  'remove front': (_, n, r) => `Takes ${r} from the front of ${n}`,
  'remove back': (_, n, r) => `Takes ${r} from the end of ${n}`,
  'remove index': (w, n) => `Removes ${w} from ${n}`,
  'remove key': (w, n) => `Removes ${w} from ${n}`,
  'peek front': (_, n, r) => `Looks at the front of ${n}: ${r}`,
  'peek back': (_, n, r) => `Looks at the end of ${n}: ${r}`,
  'lookup index': (w, n, r) => `Reads ${n}[${w}]: ${r}`,
  'lookup key': (w, n, r) => `Looks up ${w} in ${n}: ${r === 'true' ? 'found' : r === 'false' || r === 'null' ? 'not found' : r}`,
  'clear all': (_, n) => `Empties ${n}`,
};

function explainOp(e: Extract<TraceEvent, { type: 'op' }>, c: CollectionOp, target: HeapObject, name: string, state: ProgramState): string {
  const args = e.args.map((a) => inline(state, a));
  const result = inline(state, e.result);
  if (e.method === 'push') return `Pushes ${args[0]} onto ${name}`;
  if (e.method === 'pop') return `Pops ${result} off ${name}`;
  if (isHeapClass(target)) {
    if (c.op === 'insert') return `Adds ${args[0]} to the heap ${name}`;
    if (c.op === 'remove' && args.length === 0) return `Takes the top of the heap ${name}: ${result}`;
    if (c.op === 'peek') return `Looks at the top of the heap ${name}: ${result}`;
  }
  if (target.kind === 'map' && c.op === 'insert') {
    const value = e.method === 'put' || e.method === 'putIfAbsent' ? args[1] : result;
    const old = e.method === 'put' && e.result !== null ? ` (was ${result})` : '';
    return `Stores ${args[0]} → ${value} in ${name}${old}`;
  }
  if (target.kind === 'set' && c.op === 'insert') return e.result === false ? `${args[0]} is already in ${name}` : `Adds ${args[0]} to ${name}`;
  if (c.op === 'write') return `Sets ${name}[${args[0]}] to ${args[1]} (was ${result})`;
  const what = c.op === 'insert' && args.length === 2 ? `${args[1]} at ${args[0]}` : (args[0] ?? '');
  return (SENTENCE[`${c.op} ${c.at}`] ?? ((w, n) => `${e.method}(${w}) on ${n}`))(what, name, result);
}

export interface Played {
  state: ProgramState;
  /** The same state without variables of loops that have ended: what the code can still use. */
  scoped: ProgramState;
  changes: StepChanges;
  /** What the line that just ran did. */
  events: VizEvent[];
  /** Array cells that line read. */
  reads: [string, number][];
}

/** The trace keeps a variable until its method returns; Java ends one declared in a loop with the loop. */
function trim(state: ProgramState, analysis: CodeAnalysis | null | undefined): ProgramState {
  if (!analysis) return state;
  const stack = state.stack.map((f) => {
    const scope = scopeOf(f.method);
    const gone = (name: string) => {
      const declared = analysis.variables.filter((v) => v.scope === scope && v.name === name);
      return declared.length > 0 && declared.every((v) => {
        const around = analysis.loops.filter((l) => inside(v.line, l.startLine, l.endLine)).sort((a, b) => b.startLine - a.startLine)[0];
        return around !== undefined && !inside(f.line, v.line, around.endLine);
      });
    };
    return { ...f, locals: new Map([...f.locals].filter(([name]) => !gone(name))) };
  });
  return { ...state, stack };
}

const noChanges = (): StepChanges => ({
  locals: new Set(), slots: new Set(), objects: new Set(), statics: new Set(), frames: new Set(), notes: [],
});

/**
 * Replays a trace up to a step and describes, as standard events, what happened since the step
 * before it. `lastLine` hides the driver added after the user's code.
 */
export function play(trace: TraceEvent[], steps: Step[], index: number, analysis: CodeAnalysis | null | undefined, lastLine = Infinity): Played {
  const state = emptyState();
  let changes = noChanges();
  const events: VizEvent[] = [];
  const reads: [string, number][] = [];
  const step = steps[index];
  if (!step) return { state, scoped: state, changes, events, reads };
  const from = index > 0 ? steps[index - 1].eventIndex + 1 : 0;
  const flow = new ControlFlow(analysis);
  const created = new Set<string>();

  for (let i = 0; i <= step.eventIndex; i++) {
    const e = trace[i];
    if (i === from) changes = noChanges();
    const moved = e.type === 'line' ? flow.move(e.frame, e.line) : null;
    if (i >= from) {
      const top = state.stack[state.stack.length - 1];
      const line = top && top.line > 0 ? top.line : null;
      if (e.type === 'reads') reads.push(...e.cells);
      if (line === null || line <= lastLine) describe(e, moved, line);
    }
    if (e.type === 'return') flow.drop(e.frame);
    apply(state, e, changes);
  }
  for (const e of events) if (e.op === 'create' && e.object) e.explanation = `Creates ${e.target} ${inline(state, { ref: e.object })}`;
  return { state, scoped: trim(state, analysis), changes, events, reads };

  function describe(e: TraceEvent, moved: ReturnType<ControlFlow['move']> | null, line: number | null) {
    const push = (op: Operation, target: string, explanation: string, more: Partial<VizEvent> = {}) =>
      events.push({ id: e.seq * 4 + (events.length && Math.floor(events[events.length - 1].id / 4) === e.seq ? (events[events.length - 1].id % 4) + 1 : 0), step: index, line, op, target, explanation, ...more });
    switch (e.type) {
      case 'line': {
        const b = moved?.branch;
        if (b) {
          push('branch', b.info.text, b.taken === null ? `Checks ${b.info.text}` : `${b.info.text} is ${b.taken}`, b.taken === null ? {} : { after: b.taken });
        }
        const l = moved?.loop;
        if (l && l.info.startLine <= lastLine) push('loop', l.info.text, `Round ${l.round} of the loop ${l.info.kind} (${l.info.text})`, { after: l.round });
        break;
      }
      case 'local': {
        if (e.name.startsWith('$') || e.name === 'this') break;
        const frame = state.stack.find((f) => f.id === e.frame);
        const before = frame?.locals.get(e.name);
        const value = inline(state, e.value);
        const verb = isRef(e.value) ? 'points to' : 'is';
        if (before === undefined) push('declare', e.name, `${e.name} ${verb} ${value}`, { after: e.value });
        else push('assign', e.name, isRef(e.value) ? `${e.name} now points to ${value}` : inline(state, before) === value ? `${e.name} is set to ${value} again` : `${e.name} changes from ${inline(state, before)} to ${value}`, { before, after: e.value });
        break;
      }
      case 'new':
        created.add(e.id); // shown by the event that refers to it
        break;
      case 'arrayWrite': {
        // The values of `new int[] {r, c}` before anything refers to it: one new array, not three writes.
        if (created.has(e.id) && !named(state, e.id)) {
          if (!events.some((x) => x.op === 'create' && x.object === e.id)) {
            push('create', shortClass(state.heap.get(e.id)!.className), '', { object: e.id, after: { ref: e.id } });
          }
          break;
        }
        const name = `${nameOf(state, e.id)}[${e.index}]`;
        push('write', name, named(state, e.id) ? `${name} changes from ${inline(state, e.old)} to ${inline(state, e.value)}` : `Puts ${inline(state, e.value)} at position ${e.index} of a new ${shortClass(state.heap.get(e.id)?.className ?? 'array')}`, { object: e.id, slot: e.index, before: e.old, after: e.value });
        break;
      }
      case 'reads': {
        const seen = new Set<string>();
        const parts: string[] = [];
        for (const [id, i] of e.cells) {
          if (seen.has(`${id}:${i}`)) continue;
          seen.add(`${id}:${i}`);
          const v = state.heap.get(id)?.values[i];
          // A loop over s.toCharArray() reads an array no variable holds.
          if (v !== undefined) parts.push(named(state, id) ? `${nameOf(state, id)}[${i}] = ${inline(state, v)}` : `${inline(state, v)} at position ${i}`);
        }
        if (parts.length === 0) break;
        const [id, i] = e.cells[0];
        push('read', named(state, id) ? `${nameOf(state, id)}[${i}]` : `position ${i}`, `Reads ${parts.slice(0, 4).join(', ')}${parts.length > 4 ? ', …' : ''}`, {
          object: id,
          slot: i,
          after: state.heap.get(id)?.values[i],
        });
        break;
      }
      case 'fieldWrite': {
        const o = state.heap.get(e.id);
        const owner = state.stack[state.stack.length - 1]?.locals.get('this');
        const name = owner && isRef(owner) && owner.ref === e.id ? e.field : `${nameOf(state, e.id)}.${e.field}`;
        const link = isRef(e.value) || isRef(e.old);
        push(link ? 'link' : 'assign', name, link ? `${name} now points to ${inline(state, e.value)} (was ${inline(state, e.old)})` : `${name} changes from ${inline(state, e.old)} to ${inline(state, e.value)}`, {
          object: o?.id,
          slot: e.field,
          before: e.old,
          after: e.value,
        });
        break;
      }
      case 'staticWrite':
        push('assign', e.field, `${e.field} changes from ${inline(state, e.old)} to ${inline(state, e.value)}`, { before: e.old, after: e.value });
        break;
      case 'op': {
        const o = state.heap.get(e.id);
        if (!o) break;
        const c = collectionOp(e.method, e.args, o);
        const name = nameOf(state, e.id);
        // The change itself was the event just before this one.
        const last = events[events.length - 1];
        const change = last?.op === 'change' && last.object === e.id ? events.pop() : undefined;
        push(c.op, name, explainOp(e, c, o, name, state), { object: e.id, before: change?.before, after: c.op === 'insert' ? e.args[e.args.length - 1] : e.result });
        break;
      }
      case 'collectionChange':
        push('change', nameOf(state, e.id), `${nameOf(state, e.id)} now has ${e.value.length} element${e.value.length === 1 ? '' : 's'}`, {
          object: e.id,
          before: e.old.length,
          after: e.value.length,
        });
        break;
      case 'textChange':
        push('change', nameOf(state, e.id), `${nameOf(state, e.id)} becomes ${JSON.stringify(e.value)}`, { object: e.id, before: e.old, after: e.value });
        break;
      case 'call': {
        const args = Object.entries(e.args ?? {});
        if (e.depth === 1 || e.method.endsWith('<clinit>')) break;
        const what = `${shortMethod(e.method)}(${args.map(([, v]) => inline(state, v)).join(', ')})`;
        push('call', shortMethod(e.method), e.method.endsWith('<init>') ? `Creates ${what}` : `Calls ${what}`);
        break;
      }
      case 'return': {
        const f = state.stack.find((x) => x.id === e.frame);
        if (!f || f.method.endsWith('<init>') || f.method.endsWith('<clinit>') || f.depth === 1) break;
        const v = e.value ?? null;
        push('return', shortMethod(f.method), e.threw ? `${shortMethod(f.method)} ends with an exception` : v === null ? `${shortMethod(f.method)} returns` : `${shortMethod(f.method)} returns ${inline(state, v)}`, { after: v });
        break;
      }
      case 'exception':
        push('throw', shortClass(e.class), `${shortClass(e.class)}${e.message ? `: ${e.message}` : ''}`);
        break;
      case 'output':
        push('output', 'output', `Prints ${JSON.stringify(e.text)}`, { after: e.text });
        break;
    }
  }
}

export { label };
