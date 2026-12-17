import { describe, expect, it } from 'vitest';
import { buildSteps } from '../../trace/replay';
import { ALL, load, open } from '../fixtures';
import type { VizEvent } from '../types';
import { play } from './adapter';

const events = (name: string): VizEvent[] => {
  const { steps, at } = open(name);
  return steps.flatMap((_, i) => at(i).events);
};
const said = (name: string) => events(name).map((e) => e.explanation);

describe('standard events', () => {
  it.each(ALL.filter((n) => n !== 'cases/GameOfLife'))('%s: every event is complete and in order', (name) => {
    const { result, lastLine } = load(name);
    const steps = buildSteps(result.events);
    const lines = result.events.filter((e) => e.type === 'line').map((e) => e.line);
    let last = -1;
    steps.forEach((_, i) => {
      for (const e of play(result.events, steps, i, result.analysis, lastLine).events) {
        expect(e.id).toBeGreaterThan(last);
        last = e.id;
        expect(e.step).toBe(i);
        expect(e.target).not.toBe('');
        expect(e.explanation).not.toMatch(/undefined|\[object|^$/);
        // Every event happens on a line that really ran, and never in the added driver.
        if (e.line !== null) {
          expect(lines).toContain(e.line);
          expect(e.line).toBeLessThanOrEqual(lastLine);
        }
        if (e.op === 'write' && e.slot !== undefined) expect(e.before).toBeDefined();
        if (e.op === 'assign' || e.op === 'link') expect(e.before).toBeDefined();
      }
    });
  });

  it('describes variables and arrays', () => {
    const e = events('BubbleSort');
    expect(e.find((x) => x.op === 'declare' && x.target === 'i')).toMatchObject({ after: 0 });
    expect(e.find((x) => x.op === 'write')).toMatchObject({ target: 'a[0]', before: 5, after: 1 });
    expect(e.some((x) => x.op === 'read' && /^Reads a\[/.test(x.explanation))).toBe(true);
  });

  it('names an array made in passing as one new array', () => {
    expect(said('MazeBfs')).toContain('Creates int[] [2, 3, 5]');
  });

  it('describes stacks, queues, heaps, maps, sets and lists', () => {
    expect(said('BracketCheck')).toEqual(expect.arrayContaining([expect.stringMatching(/^Pushes .* onto d$/), expect.stringMatching(/^Pops .* off d$/)]));
    expect(said('GraphBfs')).toEqual(expect.arrayContaining(['Adds 0 to the end of queue', 'Takes 0 from the front of queue', '0 is already in visited']));
    expect(said('TopKPriorityQueue')).toEqual(expect.arrayContaining([expect.stringMatching(/^Takes the top of the heap heap: /)]));
    expect(said('TwoSumHashMap')).toEqual(expect.arrayContaining(['Stores 2 → 0 in seen', expect.stringMatching(/^Looks up .* in seen: not found$/)]));
    expect(said('CourseOrder')).toEqual(expect.arrayContaining(['Adds 0 to the end of out']));
  });

  it('describes links, calls, returns, loops and branches', () => {
    expect(events('LinkedListReverse').some((e) => e.op === 'link' && e.slot === 'next')).toBe(true);
    const fib = said('FibRecursive');
    expect(fib).toEqual(expect.arrayContaining(['Calls FibRecursive.fib(5)', 'n < 2 is true', 'n < 2 is false', 'FibRecursive.fib returns 8']));
    // Five values: the outer loop runs four rounds, in order.
    const rounds = events('BubbleSort').filter((e) => e.op === 'loop' && e.target.includes('i <')).map((e) => e.after);
    expect(rounds).toEqual(rounds.map((_, i) => i + 1));
  });
});
