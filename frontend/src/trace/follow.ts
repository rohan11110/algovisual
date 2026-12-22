// Finding the moments a line runs or a variable changes, for jumping between them.

import type { Step } from './replay';
import { isRef, type TraceEvent, type Value } from './types';

export type Follow =
  | { kind: 'line'; line: number }
  /** A variable of one call, and whatever it refers to. `frame` is the call it was picked in. */
  | { kind: 'variable'; name: string; frame: string };

/** How many times each line ran. */
export function lineCounts(steps: Step[], lastLine = Infinity): Map<number, number> {
  const out = new Map<number, number>();
  for (const s of steps) if (s.line !== null && s.line <= lastLine) out.set(s.line, (out.get(s.line) ?? 0) + 1);
  return out;
}

/** The steps to stop at, in order: where the line is about to run, or right after the variable changed. */
export function stops(events: TraceEvent[], steps: Step[], follow: Follow): number[] {
  if (follow.kind === 'line') return steps.flatMap((s, i) => (s.line === follow.line ? [i] : []));

  const out: number[] = [];
  // Objects the variable holds now, and the rows of an array it holds.
  let held = new Set<string>();
  const inner = new Map<string, Value[]>();
  const hold = (v: Value) => {
    held = new Set();
    if (!isRef(v)) return;
    held.add(v.ref);
    for (const x of inner.get(v.ref) ?? []) if (isRef(x) && inner.has(x.ref)) held.add(x.ref);
  };
  let step = 0;
  let before: Value | undefined;
  const changed = () => {
    if (out[out.length - 1] !== step) out.push(step);
  };
  events.forEach((e, i) => {
    while (step < steps.length - 1 && steps[step].eventIndex < i) step++;
    switch (e.type) {
      case 'new':
        if (e.kind === 'array') inner.set(e.id, e.values ?? []);
        break;
      case 'call':
        if (e.frame === follow.frame && e.args && follow.name in e.args) {
          before = e.args[follow.name];
          hold(before);
          changed();
        }
        break;
      case 'local':
        if (e.frame !== follow.frame || e.name !== follow.name) break;
        hold(e.value);
        if (before === undefined || !same(before, e.value)) changed();
        before = e.value;
        break;
      case 'arrayWrite':
      case 'fieldWrite':
        if (held.has(e.id) && !same(e.old, e.value)) changed();
        break;
      case 'collectionChange':
      case 'textChange':
        if (held.has(e.id)) changed();
        break;
    }
  });
  return out;
}

const same = (a: Value, b: Value) => a === b || (typeof a === 'object' && typeof b === 'object' && JSON.stringify(a) === JSON.stringify(b));

/** Where to go from a step: the stop after it (or before it), starting over at the other end. */
export function nextStop(all: number[], from: number, back = false): number | null {
  if (all.length === 0) return null;
  return back ? (all.findLast((s) => s < from) ?? all[all.length - 1]) : (all.find((s) => s > from) ?? all[0]);
}
