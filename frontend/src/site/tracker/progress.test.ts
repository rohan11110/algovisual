import { describe, expect, it } from 'vitest';
import { safeNext } from '../pages/AuthPages';
import type { ProblemRow, Progress, Sheet } from '../types';
import { count, isFiltered, matches, NO_FILTERS, readFilters, sheetTopics, writeFilters } from './progress';

const row = (slug: string, number: number, title: string, difficulty: ProblemRow['difficulty'], topics: string[]): ProblemRow => ({
  slug,
  number,
  title,
  difficulty,
  topics,
  url: `https://leetcode.com/problems/${slug}/`,
});

const twoSum = row('two-sum', 1, 'Two Sum', 'Easy', ['Array', 'Hash Table']);
const threeSum = row('3sum', 15, '3Sum', 'Medium', ['Array', 'Two Pointers', 'Sorting']);
const median = row('median-of-two-sorted-arrays', 4, 'Median of Two Sorted Arrays', 'Hard', ['Array', 'Binary Search']);

const done = (over: Partial<Progress> = {}): Progress => ({
  solved: true,
  solvedAt: '2026-12-01T10:00:00Z',
  source: 'manual',
  revisit: false,
  note: null,
  hasCode: false,
  code: null,
  updatedAt: '2026-12-01T10:00:00Z',
  ...over,
});

describe('matches', () => {
  it('passes everything with no filters', () => {
    expect([twoSum, threeSum, median].every((p) => matches(p, undefined, NO_FILTERS))).toBe(true);
  });

  it('searches titles and topics, case-insensitively', () => {
    const f = (q: string) => ({ ...NO_FILTERS, q });
    expect(matches(twoSum, undefined, f('two s'))).toBe(true);
    expect(matches(threeSum, undefined, f('two pointers'))).toBe(true);
    expect(matches(twoSum, undefined, f('pointers'))).toBe(false);
  });

  it('treats a number as the problem number, not a substring of the title', () => {
    const f = (q: string) => ({ ...NO_FILTERS, q });
    expect(matches(threeSum, undefined, f('15'))).toBe(true);
    expect(matches(threeSum, undefined, f('#15'))).toBe(true);
    expect(matches(threeSum, undefined, f('1'))).toBe(false);
    expect(matches(twoSum, undefined, f('1'))).toBe(true);
  });

  it('filters by difficulty, topic and status', () => {
    expect(matches(median, undefined, { ...NO_FILTERS, difficulty: 'Hard' })).toBe(true);
    expect(matches(twoSum, undefined, { ...NO_FILTERS, difficulty: 'Hard' })).toBe(false);
    expect(matches(median, undefined, { ...NO_FILTERS, topic: 'Binary Search' })).toBe(true);
    expect(matches(twoSum, undefined, { ...NO_FILTERS, topic: 'Binary Search' })).toBe(false);

    expect(matches(twoSum, done(), { ...NO_FILTERS, status: 'solved' })).toBe(true);
    expect(matches(twoSum, undefined, { ...NO_FILTERS, status: 'solved' })).toBe(false);
    expect(matches(twoSum, undefined, { ...NO_FILTERS, status: 'unsolved' })).toBe(true);
    expect(matches(twoSum, done(), { ...NO_FILTERS, status: 'unsolved' })).toBe(false);
    // Starred but not solved yet still shows under "starred".
    expect(matches(twoSum, done({ solved: false, revisit: true }), { ...NO_FILTERS, status: 'revisit' })).toBe(true);
    expect(matches(twoSum, done(), { ...NO_FILTERS, status: 'revisit' })).toBe(false);
  });
});

describe('count', () => {
  it('tallies solved and starred problems, overall and by difficulty', () => {
    const c = count([twoSum, threeSum, median], {
      'two-sum': done(),
      '3sum': done({ solved: false, revisit: true }),
      'not-in-this-list': done(),
    });
    expect(c.solved).toBe(1);
    expect(c.total).toBe(3);
    expect(c.revisit).toBe(1);
    expect(c.byDifficulty).toEqual({
      Easy: { solved: 1, total: 1 },
      Medium: { solved: 0, total: 1 },
      Hard: { solved: 0, total: 1 },
    });
  });
});

describe('filters in the query string', () => {
  it('round-trips and leaves out unused filters', () => {
    const f = { q: 'sum', difficulty: 'Medium' as const, status: 'unsolved' as const, topic: 'all' };
    const params = writeFilters(f, new URLSearchParams('sheet=core'));
    expect(params.toString()).toBe('sheet=core&q=sum&difficulty=Medium&status=unsolved');
    expect(readFilters(params)).toEqual(f);
    expect(writeFilters(NO_FILTERS, params).toString()).toBe('sheet=core');
  });

  it('ignores values it does not know', () => {
    expect(readFilters(new URLSearchParams('difficulty=Impossible&status=maybe'))).toEqual(NO_FILTERS);
    expect(isFiltered(NO_FILTERS)).toBe(false);
    expect(isFiltered({ ...NO_FILTERS, q: '  ' })).toBe(false);
  });
});

describe('sheetTopics', () => {
  it('lists the most common topics first, ties by name', () => {
    const sheet: Sheet = { id: 's', title: 'S', description: '', sections: [{ title: 'A', problems: [twoSum, threeSum, median] }] };
    expect(sheetTopics(sheet)).toEqual(['Array', 'Binary Search', 'Hash Table', 'Sorting', 'Two Pointers']);
  });
});

describe('safeNext', () => {
  it('accepts only paths on this site', () => {
    expect(safeNext('/questions?status=solved')).toBe('/questions?status=solved');
    expect(safeNext(null)).toBe(null);
    expect(safeNext('https://example.com')).toBe(null);
    expect(safeNext('//example.com')).toBe(null);
    expect(safeNext('/\\example.com')).toBe(null);
  });
});
