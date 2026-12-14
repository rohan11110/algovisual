import type { PlatformStats } from '../types';

/** Submissions per UTC day across every linked platform. */
export function combinedCalendar(stats: PlatformStats[]): Map<string, number> {
  const out = new Map<string, number>();
  for (const s of stats) for (const [day, n] of Object.entries(s.calendar)) out.set(day, (out.get(day) ?? 0) + n);
  return out;
}

export const isoDay = (d: Date) => d.toISOString().slice(0, 10);

function addDays(d: Date, n: number): Date {
  const x = new Date(d);
  x.setUTCDate(x.getUTCDate() + n);
  return x;
}

export interface Streaks {
  activeDays: number;
  longest: number;
  /** Days in a row up to today, or up to yesterday if today has nothing yet. */
  current: number;
}

export function streaks(calendar: Map<string, number>, today: Date): Streaks {
  let longest = 0;
  let run = 0;
  let active = 0;
  for (let i = 364; i >= 0; i--) {
    const n = calendar.get(isoDay(addDays(today, -i))) ?? 0;
    if (n > 0) {
      active++;
      run++;
      longest = Math.max(longest, run);
    } else run = 0;
  }
  let current = 0;
  let d = (calendar.get(isoDay(today)) ?? 0) > 0 ? today : addDays(today, -1);
  while ((calendar.get(isoDay(d)) ?? 0) > 0) {
    current++;
    d = addDays(d, -1);
  }
  return { activeDays: active, longest, current };
}

export interface HeatCell {
  day: string;
  count: number;
  /** 0 = nothing; 1–4 by the day's percentile among active days. */
  level: number;
  row: number;
  col: number;
}

/**
 * A year of days in weeks (columns, Sunday on top), ending today. Levels rank active days against
 * each other, so one huge day does not wash out the rest.
 */
export function heatGrid(calendar: Map<string, number>, today: Date): { cells: HeatCell[]; weeks: number; months: { col: number; label: string }[] } {
  const first = addDays(today, -364);
  const start = addDays(first, -first.getUTCDay());
  const counts = [...calendar.values()].filter((n) => n > 0).sort((a, b) => a - b);
  // A day's level is its percentile among active days: the busiest is always 4.
  const level = (n: number) => {
    if (n <= 0) return 0;
    let lo = 0;
    let hi = counts.length;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (counts[mid] <= n) lo = mid + 1;
      else hi = mid;
    }
    return Math.max(1, Math.ceil((4 * lo) / counts.length));
  };
  const cells: HeatCell[] = [];
  const months: { col: number; label: string }[] = [];
  let lastMonth = -1;
  for (let d = start, i = 0; d <= today; d = addDays(d, 1), i++) {
    const col = Math.floor(i / 7);
    if (d < first) continue;
    const day = isoDay(d);
    const count = calendar.get(day) ?? 0;
    cells.push({ day, count, level: level(count), row: d.getUTCDay(), col });
    if (d.getUTCDate() <= 7 && d.getUTCDay() === 0 && d.getUTCMonth() !== lastMonth) {
      lastMonth = d.getUTCMonth();
      months.push({ col, label: d.toLocaleString('en', { month: 'short', timeZone: 'UTC' }) });
    }
  }
  return { cells, weeks: cells.length > 0 ? cells[cells.length - 1].col + 1 : 0, months };
}

/** 1,284 · 12.9K · 3.1M */
export function compact(n: number): string {
  if (Math.abs(n) < 10_000) return n.toLocaleString('en');
  if (Math.abs(n) < 1_000_000) return `${(n / 1000).toFixed(n < 100_000 ? 1 : 0).replace(/\.0$/, '')}K`;
  return `${(n / 1_000_000).toFixed(1).replace(/\.0$/, '')}M`;
}

/** Topic counts merged across platforms (case-insensitive names), most first. */
export function mergedTopics(stats: PlatformStats[], limit: number): [string, number][] {
  const byKey = new Map<string, [string, number]>();
  for (const s of stats) {
    for (const [name, n] of Object.entries(s.topics)) {
      const key = name.toLowerCase();
      const cur = byKey.get(key);
      byKey.set(key, [cur?.[0] ?? name, (cur?.[1] ?? 0) + n]);
    }
  }
  return [...byKey.values()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])).slice(0, limit);
}
