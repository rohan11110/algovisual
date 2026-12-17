import { describe, expect, it } from 'vitest';
import { open } from '../engine/fixtures';
import { lineCounts, nextStop, stops } from './follow';

const frameOf = (run: ReturnType<typeof open>, method: string) => {
  const call = run.result.events.find((e) => e.type === 'call' && e.method === method);
  return call?.type === 'call' ? call.frame : '';
};

describe('following a line or a variable', () => {
  it('counts how often each line ran, without the added driver', () => {
    const run = open('cases/LongestSubstring'); // eight characters
    const counts = lineCounts(run.steps, 13);
    expect(counts.get(3)).toBe(1);
    expect(counts.get(5)).toBe(9); // the loop header: eight rounds and the final check
    expect(counts.get(6)).toBe(8);
    expect(Math.max(...counts.keys())).toBeLessThanOrEqual(13);
  });

  it('stops each time a line is about to run', () => {
    const run = open('cases/LongestSubstring');
    const all = stops(run.result.events, run.steps, { kind: 'line', line: 6 });
    expect(all).toHaveLength(8);
    for (const i of all) expect(run.steps[i].line).toBe(6);
  });

  it('stops right after each change of a number', () => {
    const run = open('cases/LongestSubstring'); // "abcabcbb": left goes 0, 1, 2, 3, 5, 7
    const all = stops(run.result.events, run.steps, { kind: 'variable', name: 'left', frame: frameOf(run, 'Solution.lengthOfLongestSubstring') });
    expect(all.map((i) => run.at(i).state.stack.at(-1)!.locals.get('left'))).toEqual([0, 1, 2, 3, 5, 7]);
  });

  it('stops when the contents of what a variable holds change', () => {
    const run = open('cases/LongestSubstring');
    const all = stops(run.result.events, run.steps, { kind: 'variable', name: 'last', frame: frameOf(run, 'Solution.lengthOfLongestSubstring') });
    expect(all).toHaveLength(9); // created, then one put per character
    for (const i of all) expect(run.at(i).changes.objects.size + run.at(i).changes.locals.size).toBeGreaterThan(0);
    // Writing to a row of a 2D array changes the variable that holds the array.
    const dp = open('GridPathsDp');
    const view = dp.views.find((v) => v.kind === 'dp')!;
    const named = dp.result.events.find((e) => e.type === 'local' && typeof e.value === 'object' && e.value !== null && 'ref' in e.value && e.value.ref === view.targets[0]);
    if (named?.type !== 'local') throw new Error('no variable holds the table');
    // One line can write several cells: that is one stop.
    const writing = dp.steps.filter((_, i) => dp.at(i).events.some((e) => e.op === 'write' && e.before !== e.after)).length;
    expect(stops(dp.result.events, dp.steps, { kind: 'variable', name: named.name, frame: named.frame }).length).toBeGreaterThanOrEqual(writing);
  });

  it('keeps calls apart', () => {
    const run = open('FibRecursive');
    const calls = run.result.events.filter((e) => e.type === 'call' && e.args && 'n' in e.args);
    const all = calls.map((c) => stops(run.result.events, run.steps, { kind: 'variable', name: 'n', frame: (c as { frame: string }).frame }));
    for (const s of all) expect(s).toHaveLength(1);
    expect(new Set(all.map((s) => s[0])).size).toBe(calls.length);
  });

  it('goes to the next stop and starts over', () => {
    expect(nextStop([2, 5, 9], 0)).toBe(2);
    expect(nextStop([2, 5, 9], 5)).toBe(9);
    expect(nextStop([2, 5, 9], 9)).toBe(2);
    expect(nextStop([2, 5, 9], 5, true)).toBe(2);
    expect(nextStop([2, 5, 9], 2, true)).toBe(9);
    expect(nextStop([], 2)).toBeNull();
  });
});
