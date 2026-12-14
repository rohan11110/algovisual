import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { apply, buildSteps, emptyState, formatValue, shortMethod, stateAt, type ProgramState } from './replay';
import type { RunResult, TraceEvent, Value } from './types';

const dir = join(__dirname, '..', '__fixtures__');
const fixtures = readdirSync(dir)
  .filter((f) => f.endsWith('.json'))
  .map((f) => [f.replace(/\.json$/, ''), JSON.parse(readFileSync(join(dir, f), 'utf8')) as RunResult] as const);
const fixture = (name: string) => fixtures.find(([n]) => n === name)![1];

/** The value a write event says was there before it, read from the replayed state. */
function currentValue(state: ProgramState, e: TraceEvent): Value | undefined {
  switch (e.type) {
    case 'arrayWrite':
      return state.heap.get(e.id)?.values[e.index];
    case 'fieldWrite':
      return state.heap.get(e.id)?.fields.get(e.field);
    case 'staticWrite':
      // A static written for the first time held its default value, which only the event knows.
      return state.statics.get(`${e.class}.${e.field}`) ?? e.old;
    default:
      return undefined;
  }
}

describe.each(fixtures.filter(([, r]) => r.events.length > 0))('replay of %s', (_name, result) => {
  const events = result.events;
  const steps = buildSteps(events);

  it('agrees with every old value the backend recorded', () => {
    const state = emptyState();
    for (const e of events) {
      if (e.type === 'arrayWrite' || e.type === 'fieldWrite' || e.type === 'staticWrite') {
        expect(currentValue(state, e), `seq ${e.seq}`).toEqual(e.old);
      }
      if (e.type === 'textChange') expect(state.heap.get(e.id)?.text, `seq ${e.seq}`).toBe(e.old);
      if (e.type === 'collectionChange') {
        const o = state.heap.get(e.id)!;
        expect(o.kind === 'map' ? o.entries : o.values, `seq ${e.seq}`).toEqual(e.old);
      }
      apply(state, e);
    }
  });

  it('keeps call depth in step with the stack', () => {
    const state = emptyState();
    for (const e of events) {
      if (e.type === 'call') expect(e.depth, `seq ${e.seq}`).toBe(state.stack.length + 1);
      apply(state, e);
    }
  });

  it('ends with the program output and an empty stack', () => {
    const { state } = stateAt(events, steps, steps.length - 1);
    expect(state.output).toBe(result.stdout);
    expect(state.stack).toEqual([]);
  });

  it('has a line for every step but the last, and the right frame on top', () => {
    steps.forEach((s, i) => {
      if (i < steps.length - 1) expect(s.line).not.toBeNull();
      if (s.line === null) return;
      const { state } = stateAt(events, steps, i);
      const top = state.stack[state.stack.length - 1];
      expect(top.line).toBe(s.line);
      expect(top.method).toBe(s.method);
    });
  });

  it('only highlights values that exist in the state', () => {
    steps.forEach((_, i) => {
      const { state, changes } = stateAt(events, steps, i);
      for (const id of changes.objects) expect(state.heap.has(id)).toBe(true);
      for (const key of changes.statics) expect(state.statics.has(key)).toBe(true);
    });
  });
});

describe('step changes', () => {
  it('highlight the local a line assigned', () => {
    const r = fixture('LinkedListReverse');
    const steps = buildSteps(r.events);
    // seq 14 assigns tail on line 25; the step after line 25 reports it.
    const i = steps.findIndex((_s, k) => k > 0 && steps[k - 1].line === 25);
    const { changes } = stateAt(r.events, steps, i);
    expect([...changes.locals]).toContain('f1:tail');
  });

  it('reports a return value with the method name', () => {
    const r = fixture('FibRecursive');
    const steps = buildSteps(r.events);
    const notes = steps.flatMap((_, i) => stateAt(r.events, steps, i).changes.notes);
    expect(notes.some((n) => /^FibRecursive\.fib returned \d+$/.test(n))).toBe(true);
  });

  it('reports an uncaught exception', () => {
    const r = fixture('UncaughtException');
    const steps = buildSteps(r.events);
    const last = stateAt(r.events, steps, steps.length - 1);
    expect(last.changes.notes.join('\n')).toMatch(/ArrayIndexOutOfBoundsException: Index 5 out of bounds/);
    expect(last.changes.notes.join('\n')).toMatch(/ended with an exception/);
  });
});

describe('formatting', () => {
  it('formats every value shape', () => {
    expect(formatValue(null)).toBe('null');
    expect(formatValue(3)).toBe('3');
    expect(formatValue(true)).toBe('true');
    expect(formatValue('a"b')).toBe('"a\\"b"');
    expect(formatValue({ char: 'x' })).toBe("'x'");
    expect(formatValue({ long: '9007199254740993' })).toBe('9007199254740993');
    expect(formatValue({ double: 'NaN' })).toBe('NaN');
    expect(formatValue({ enum: 'pkg.Color', name: 'RED' })).toBe('Color.RED');
  });

  it('names constructors, static initialisers and lambdas', () => {
    expect(shortMethod('A$Node.<init>')).toBe('new Node');
    expect(shortMethod('A.<clinit>')).toBe('A (static init)');
    expect(shortMethod('A.lambda$main$0')).toBe('A lambda');
    expect(shortMethod('A.main')).toBe('A.main');
  });
});
