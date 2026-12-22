// What the model builders share: the moment being drawn, and how to read cells and pointers from it.

import type { Frame, HeapObject, ProgramState } from '../trace/replay';
import { isRef, type TraceEvent, type Value } from '../trace/types';
import type { Played } from './java/adapter';
import type { Engine } from './models';
import { label, scopeOf } from './naming';
import { liveObjects } from './profile';
import type { Cell, Mark, TextVariable, View } from './types';

export const MAX_CELLS = 40;
export const MAX_NODES = 200;

export const textWidth = (s: string) => Math.max(34, s.length * 7.3 + 18);

export interface Context {
  engine: Engine;
  played: Played;
  /** Index of the last event applied. */
  at: number;
}

export const topFrame = (state: ProgramState): Frame | undefined => state.stack[state.stack.length - 1];

/** The innermost frame of a method, lambdas included. */
export function frameIn(state: ProgramState, scope: string): Frame | undefined {
  for (let i = state.stack.length - 1; i >= 0; i--) if (scopeOf(state.stack[i].method) === scope) return state.stack[i];
  return undefined;
}

/** The targets that exist and can still be reached by the program at this step. */
export function present(c: Context, view: View): HeapObject[] {
  const { scoped: state } = c.played;
  const live = liveObjects(state);
  return view.targets.filter((id) => live.has(id)).map((id) => state.heap.get(id)).filter((o): o is HeapObject => !!o);
}

/** Integer variables of the running frame that point into a dimension. */
export function pointersInto(state: ProgramState, names: string[] | undefined, length: number, frame = topFrame(state)): Record<number, string[]> {
  const out: Record<number, string[]> = {};
  if (!frame) return out;
  const self = frame.locals.get('this');
  const fields = self && isRef(self) ? state.heap.get(self.ref)?.fields : undefined;
  for (const n of names ?? []) {
    const v = frame.locals.get(n) ?? fields?.get(n);
    if (typeof v === 'number' && Number.isInteger(v) && v >= 0 && v <= length) (out[v] ??= []).push(n);
  }
  return out;
}

export function cellOf(c: Context, id: string, i: number, v: Value, extra: Mark[] = []): Cell {
  const marks = [...extra];
  if (c.played.changes.slots.has(`${id}:${i}`)) marks.push('changed');
  else if (c.played.reads.some(([o, k]) => o === id && k === i)) marks.push('read');
  return { text: v === null ? '·' : label(c.played.scoped, v), marks };
}

/** The value a variable has for the code of a frame: a local, or a field of the object it runs on. */
export function valueIn(state: ProgramState, frame: Frame, v: TextVariable): Value | undefined {
  if (scopeOf(frame.method) === v.scope) return frame.locals.get(v.name);
  const self = frame.locals.get('this');
  const o = self && isRef(self) ? state.heap.get(self.ref) : undefined;
  return o?.className === v.scope ? o.fields.get(v.name) : state.statics.get(`${v.scope}.${v.name}`);
}

/** "dp[4] = 5, using dp[3] = 3 and dp[2] = 2": what the step wrote into some objects, and from which of their cells. */
export function caption(c: Context, ids: Set<string | undefined>, cellName: (id: string, i: number) => string): string | null {
  const { scoped: state, events, reads } = c.played;
  const writes = events.filter((e) => e.op === 'write' && e.object !== undefined && ids.has(e.object));
  const write = writes.at(-1);
  if (!write) return null;
  const from = [...new Map(reads.filter(([id]) => ids.has(id)).map(([id, i]) => [`${id}:${i}`, { id, i }])).values()]
    .filter((x) => !(x.id === write.object && x.i === write.slot))
    .map((x) => `${cellName(x.id, x.i)} = ${label(state, state.heap.get(x.id)!.values[x.i])}`);
  const what = `${cellName(write.object!, write.slot as number)} = ${label(state, write.after ?? null)}`;
  // A loop on a single line writes many cells in one step: what each came from cannot be told apart.
  const cells = new Set(writes.map((e) => `${e.object}:${e.slot}`)).size;
  if (cells > 1) return `${cells} places written, the last one ${what}`;
  return from.length > 0 ? `${what}, using ${from.join(' and ')}` : what;
}

/** The keys this step used, per map: the first arguments of its operations on it. */
export function keysUsed(c: Context): Map<string, { key: string; stored: boolean }[]> {
  const used = new Map<string, { key: string; stored: boolean }[]>();
  const first = c.played.events[0]?.id ?? Infinity;
  for (let i = c.at; i >= 0; i--) {
    const e: TraceEvent = c.engine.result.events[i];
    if (e.seq * 4 + 3 < first) break;
    if (e.type === 'op' && e.args.length > 0) used.set(e.id, [...(used.get(e.id) ?? []), { key: label(c.played.scoped, e.args[0]), stored: /^(put|merge|compute)/.test(e.method) }]);
  }
  return used;
}
