import { describe, expect, it } from 'vitest';
import { dropDraft, loadDraft, saveDraft, type Draft } from './drafts';

class Memory {
  items = new Map<string, string>();
  constructor(readonly limit = Infinity) {}
  get length() {
    return this.items.size;
  }
  key(i: number) {
    return [...this.items.keys()][i] ?? null;
  }
  getItem(k: string) {
    return this.items.get(k) ?? null;
  }
  setItem(k: string, v: string) {
    let size = k.length + v.length;
    for (const [a, b] of this.items) if (a !== k) size += a.length + b.length;
    if (size > this.limit) throw new Error('QuotaExceededError');
    this.items.set(k, v);
  }
  removeItem(k: string) {
    this.items.delete(k);
  }
}

const draft = (code: string): Draft => ({ code, inputs: { key: 'k', text: '[1]' }, stdin: 'in', statement: 'st' });

describe('drafts', () => {
  it('gives back everything in the editor', () => {
    const s = new Memory();
    saveDraft(null, 'two-sum', draft('a'), s);
    expect(loadDraft(null, 'two-sum', s)).toMatchObject(draft('a'));
    expect(loadDraft(null, null, s)).toBeNull();
  });

  it('moves a draft written while signed out to whoever signs in', () => {
    const s = new Memory();
    saveDraft(null, 'two-sum', draft('a'), s);
    expect(loadDraft('ann', 'two-sum', s)?.code).toBe('a');
    expect(loadDraft(null, 'two-sum', s)).toBeNull();
    expect(loadDraft('bob', 'two-sum', s)).toBeNull();
    expect(loadDraft('ann', 'two-sum', s)?.code).toBe('a');
  });

  it('keeps the newer draft when there are two', () => {
    const s = new Memory();
    saveDraft('ann', null, draft('old'), s, 1);
    saveDraft(null, null, draft('new'), s, 2);
    expect(loadDraft('ann', null, s)?.code).toBe('new');
    saveDraft(null, null, draft('older'), s, 1);
    expect(loadDraft('ann', null, s)?.code).toBe('new');
  });

  it('never shows one account the draft of another, or one to a signed-out visitor', () => {
    const s = new Memory();
    saveDraft('ann', 'two-sum', draft('a'), s);
    expect(loadDraft('bob', 'two-sum', s)).toBeNull();
    expect(loadDraft(null, 'two-sum', s)).toBeNull();
  });

  it('drops a draft', () => {
    const s = new Memory();
    saveDraft(null, 'x', draft('a'), s);
    dropDraft(null, 'x', s);
    expect(loadDraft(null, 'x', s)).toBeNull();
  });

  it('makes room by dropping the oldest draft, and nothing that is not a draft', () => {
    const s = new Memory(700);
    s.setItem('other', 'x');
    saveDraft(null, 'b', draft('b'.repeat(150)), s, 2);
    saveDraft(null, 'a', draft('a'.repeat(150)), s, 1);
    saveDraft(null, 'c', draft('c'.repeat(150)), s, 3);
    expect(loadDraft(null, 'a', s)).toBeNull();
    expect(loadDraft(null, 'b', s)).not.toBeNull();
    expect(loadDraft(null, 'c', s)).not.toBeNull();
    expect(s.getItem('other')).toBe('x');
  });

  it('works without storage, with a full one, and with damaged contents', () => {
    expect(loadDraft(null, 'x', null)).toBeNull();
    saveDraft(null, 'x', draft('a'), null);
    const full = new Memory(5);
    saveDraft(null, 'x', draft('a'), full);
    expect(loadDraft(null, 'x', full)).toBeNull();
    const s = new Memory();
    s.items.set('algotrack.draft//x', '{oops');
    expect(loadDraft(null, 'x', s)).toBeNull();
    s.items.set('algotrack.draft//x', '{"code":"a"}');
    expect(loadDraft(null, 'x', s)).toMatchObject({ code: 'a', stdin: '', inputs: { key: '', text: '' } });
  });
});
