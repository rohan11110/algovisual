import { describe, expect, it } from 'vitest';
import type { PlatformStats } from '../types';
import { combinedCalendar, compact, heatGrid, mergedTopics, streaks } from './aggregate';
import { niceTicks } from './charts';

const today = new Date('2026-12-12T08:00:00Z');

function stats(calendar: Record<string, number>, topics: Record<string, number> = {}): PlatformStats {
  return {
    platform: 'leetcode', handle: 'x', profileUrl: '', avatarUrl: null, solved: 0, levels: [], contest: null,
    calendar, topics, badges: [], ranking: null, fetchedAt: '',
  };
}

describe('profile aggregation', () => {
  it('adds calendars across platforms', () => {
    const c = combinedCalendar([stats({ '2026-12-10': 2 }), stats({ '2026-12-10': 3, '2026-12-11': 1 })]);
    expect(Object.fromEntries(c)).toEqual({ '2026-12-10': 5, '2026-12-11': 1 });
  });

  it('counts streaks; the current one survives a quiet today', () => {
    const c = combinedCalendar([stats({ '2026-12-09': 1, '2026-12-10': 1, '2026-12-11': 4, '2026-11-01': 1, '2026-11-02': 1, '2026-11-03': 1, '2026-11-04': 1 })]);
    expect(streaks(c, today)).toEqual({ activeDays: 7, longest: 4, current: 3 });
    expect(streaks(combinedCalendar([stats({ '2026-12-10': 1 })]), today).current).toBe(0);
  });

  it('lays a year out in week columns with Sunday on top, ending today', () => {
    const { cells, weeks, months } = heatGrid(new Map([['2026-12-12', 5], ['2026-12-11', 1]]), today);
    expect(cells).toHaveLength(365);
    expect(cells[cells.length - 1]).toMatchObject({ day: '2026-12-12', row: 6, level: 4 });
    expect(cells.find((c) => c.day === '2026-12-11')!.level).toBeGreaterThan(0);
    expect(weeks).toBe(53);
    expect(new Set(cells.map((c) => `${c.col}:${c.row}`)).size).toBe(365);
    expect(months.map((m) => m.label)).toContain('Dec');
  });

  it('formats big numbers compactly', () => {
    expect(compact(1284)).toBe('1,284');
    expect(compact(12_900)).toBe('12.9K');
    expect(compact(3_100_000)).toBe('3.1M');
  });

  it('merges topics by name across platforms', () => {
    expect(mergedTopics([stats({}, { Math: 3, Greedy: 1 }), stats({}, { math: 2, dp: 4 })], 2)).toEqual([['Math', 5], ['dp', 4]]);
  });
});

describe('niceTicks', () => {
  it('covers the range tightly with at most seven ticks', () => {
    const t = niceTicks(1500, 4009);
    expect(t).toEqual([1500, 2000, 2500, 3000, 3500, 4000, 4500]);
    expect(t[0]).toBeLessThanOrEqual(1500);
    expect(t[t.length - 1]).toBeGreaterThanOrEqual(4009);
    expect(t[t.length - 1] - 4009).toBeLessThan(1000);
    expect(niceTicks(1400, 1602)).toEqual([1400, 1450, 1500, 1550, 1600, 1650]);
  });
});
