// Numbers as rows of bits, aligned on the last one, for code that works with single bits.

import type { RunResult, Value } from '../trace/types';
import { topFrame, valueIn, type Context } from './context';
import type { Cell, Classification, Mark, TablesModel, View } from './types';

function whole(v: Value | undefined): bigint | null {
  if (typeof v === 'number') return Number.isInteger(v) ? BigInt(v) : null;
  return typeof v === 'object' && v !== null && 'long' in v ? BigInt(v.long) : null;
}

/** Enough columns for every value the variables take, so the table keeps its size: a multiple of 4, all 32 or 64 for a negative one. */
export function bitsNeeded(result: RunResult, c: Classification): number {
  const names = new Set(c.views.find((v) => v.kind === 'bits')?.variables?.map((v) => v.name));
  let most = 8;
  const see = (name: string, value: Value) => {
    const n = names.has(name) ? whole(value) : null;
    if (n === null) return;
    const long = typeof value === 'object';
    most = Math.max(most, n < 0n ? (long ? 64 : 32) : Math.ceil(n.toString(2).length / 4) * 4);
  };
  if (names.size === 0) return most;
  for (const e of result.events) {
    if (e.type === 'call') for (const [k, v] of Object.entries(e.args ?? {})) see(k, v);
    else if (e.type === 'local') see(e.name, e.value);
    else if (e.type === 'fieldWrite' || e.type === 'staticWrite') see(e.field, e.value);
  }
  return most;
}

export function bits(c: Context, view: View): TablesModel {
  const { scoped: state, events } = c.played;
  const width = c.engine.timeline.bits;
  const digits = (n: bigint) => BigInt.asUintN(width, n).toString(2).padStart(width, '0');
  for (let f = state.stack.length - 1; f >= 0; f--) {
    const frame = state.stack[f];
    const shown = view.variables!.flatMap((v) => {
      const n = whole(valueIn(state, frame, v));
      return n === null ? [] : [{ v, n }];
    });
    if (shown.length === 0) continue;
    const changed: string[] = [];
    const rows = shown.map(({ v, n }): Cell[] => {
      const now = digits(n);
      const write = frame === topFrame(state) ? events.find((e) => e.op === 'assign' && e.target === v.name) : undefined;
      const old = whole(write?.before);
      const before = old === null ? now : digits(old);
      const count = [...now].filter((d, i) => d !== before[i]).length;
      if (count > 0) changed.push(`${v.name} went from ${old} to ${n}: ${count} bit${count === 1 ? '' : 's'} changed`);
      return [...now].map((d, i) => ({ text: d, marks: [...(d === '1' ? (['filled'] as Mark[]) : []), ...(d !== before[i] ? (['changed'] as Mark[]) : [])] }));
    });
    const colPointers: Record<number, string[]> = {};
    for (const name of new Set(shown.flatMap((x) => x.v.pointers))) {
      const i = frame.locals.get(name);
      if (typeof i === 'number' && i >= 0 && i < width) (colPointers[width - 1 - i] ??= []).push(name);
    }
    return {
      type: 'tables',
      tables: [
        {
          type: 'table',
          name: view.title,
          rows,
          rowPointers: {},
          colPointers,
          rowNames: shown.map(({ v, n }) => `${v.name} = ${n}`),
          colNames: Array.from({ length: width }, (_, i) => String(width - 1 - i)),
          flat: false,
          tint: false,
          caption: changed.length > 0 ? changed.join('; ') : null,
          clipped: false,
        },
      ],
    };
  }
  return { type: 'tables', tables: [] };
}
