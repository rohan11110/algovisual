import { describe, expect, it } from 'vitest';
import { CONFIDENT } from './classify';
import { ALL, open } from './fixtures';
import type { TableModel, TablesModel } from './types';

const marked = (t: TableModel, mark: string) => t.rows[0].flatMap((c, i) => (c.marks.includes(mark as never) ? [i] : []));
const line = (t: TableModel) => t.rows[0].map((c) => c.text).join('');

describe('the string view', () => {
  it('shows the window of a sliding window and what is in it', () => {
    const run = open('cases/LongestSubstring'); // "abcabcbb"
    // left moves to 1 when the second "a" is reached
    const i = run.find((e) => e.target === 'left' && e.op === 'assign' && e.after === 1);
    const { tables } = run.draw('text', i) as TablesModel;
    expect(tables).toHaveLength(1);
    expect(line(tables[0])).toBe('abcabcbb');
    expect(tables[0].colPointers).toEqual({ 1: ['left'], 3: ['r'] });
    expect(marked(tables[0], 'window')).toEqual([1, 2, 3]);
    expect(tables[0].caption).toBe('The window holds 3 characters: "bca"');
  });

  it('marks a window in an array the same way', () => {
    const run = open('cases/MinWindowSum');
    const i = run.find((e) => e.target === 'start' && e.op === 'assign' && e.after === 2);
    const [t] = (run.draw('array', i) as TablesModel).tables;
    expect(t.colPointers[2]).toContain('start');
    expect(marked(t, 'window')[0]).toBe(2);
  });

  it('shows both ends moving towards each other, with no window between them', () => {
    const run = open('cases/ValidPalindrome');
    const i = run.find((e) => e.target === 'right' && e.op === 'assign');
    const [t] = (run.draw('text', i) as TablesModel).tables;
    expect(line(t)).toBe('nurses,␣run');
    expect(t.colPointers).toEqual({ 1: ['left'], 9: ['right'] });
    expect(marked(t, 'window')).toEqual([]);
  });

  it('shows every string that is walked, each with its own position', () => {
    const run = open('cases/IsSubsequence');
    const i = run.find((e) => e.target === 'j' && e.op === 'assign' && e.after === 2);
    const { tables } = run.draw('text', i) as TablesModel;
    expect(tables.map((t) => [t.name, line(t), t.colPointers])).toEqual([
      ['s', 'ace', { 1: ['i'] }],
      ['t', 'abcde', { 2: ['j'] }],
    ]);
  });

  it('follows the call that is running', () => {
    const run = open('cases/LongestPalindrome');
    // The middle "a" grows to "bab": lo is 0 and hi is 2.
    const inside = run.find((e, p) => e.target === 'hi' && e.after === 2 && p.state.stack.at(-1)!.locals.get('lo') === 0);
    expect((run.draw('text', inside) as TablesModel).tables[0].colPointers).toEqual({ 0: ['lo'], 2: ['hi'] });
    const outside = run.find((e) => e.op === 'return' && e.target.includes('expand'));
    const { tables } = run.draw('text', outside) as TablesModel;
    expect(line(tables[0])).toBe('babad');
    expect(Object.values(tables[0].colPointers).flat()).not.toContain('lo');
  });

  it('follows a loop over the characters by the reads that were recorded', () => {
    const run = open('cases/ValidAnagram'); // "anagram", "nagaram"
    expect(run.views.find((v) => v.kind === 'text')!.confidence).toBeGreaterThanOrEqual(CONFIDENT);
    const seen: string[] = [];
    for (let i = 0; i < run.steps.length; i++) {
      for (const t of (run.draw('text', i) as TablesModel).tables) for (const k of marked(t, 'read')) {
        seen.push(`${t.name}${k}`);
        expect(t.colPointers[k]).toContain('c');
      }
    }
    expect(seen).toEqual([...'anagram'].map((_, k) => `s${k}`).concat([...'nagaram'].map((_, k) => `t${k}`)));
  });

  it('shows a string being built and taken back', () => {
    const run = open('cases/GenerateParentheses');
    const i = run.find((e) => e.op === 'change' && e.after === '(()');
    const [t] = (run.draw('text', i) as TablesModel).tables;
    expect(line(t)).toBe('(()');
    expect(marked(t, 'changed')).toEqual([2]);
  });

  it('never shows text or a position the program does not have', () => {
    for (const name of ALL) {
      const run = open(name);
      if (!run.views.some((v) => v.kind === 'text')) continue;
      for (let i = 0; i < run.steps.length; i += Math.ceil(run.steps.length / 60)) {
        const { state } = run.at(i);
        const texts = new Set<unknown>();
        const numbers = new Map<string, unknown[]>();
        for (const f of state.stack) for (const [k, v] of f.locals) {
          texts.add(v);
          numbers.set(k, [...(numbers.get(k) ?? []), v]);
        }
        for (const o of state.heap.values()) {
          if (o.kind === 'text') texts.add(o.text);
          for (const [k, v] of o.fields) {
            texts.add(v);
            numbers.set(k, [...(numbers.get(k) ?? []), v]);
          }
        }
        for (const v of state.statics.values()) texts.add(v);
        const loops = new Set(run.result.analysis!.variables.flatMap((v) => v.facts.filter((f) => f.kind === 'characters').map((f) => f.vars[0])));
        for (const t of (run.draw('text', i) as TablesModel).tables) {
          if (!t.clipped) expect([...texts].some((x) => typeof x === 'string' && x.replaceAll(' ', '␣') === line(t))).toBe(true);
          for (const [at, names] of Object.entries(t.colPointers)) for (const n of names) {
            if (!loops.has(n)) expect(numbers.get(n), `${name} ${n}`).toContain(Number(at));
          }
        }
      }
    }
  });
});
