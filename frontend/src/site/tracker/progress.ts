// Filtering and counting for the question tracker. Pure functions: the page keeps the state.

import type { Difficulty, ProblemRow, Progress, Sheet } from '../types';

export const DIFFICULTIES: Difficulty[] = ['Easy', 'Medium', 'Hard'];

export type Status = 'all' | 'solved' | 'unsolved' | 'revisit';

export interface Filters {
  q: string;
  difficulty: Difficulty | 'all';
  status: Status;
  topic: string;
}

export const NO_FILTERS: Filters = { q: '', difficulty: 'all', status: 'all', topic: 'all' };

const STATUSES: Status[] = ['all', 'solved', 'unsolved', 'revisit'];

/** Filters from the page's query string, so a filtered list can be bookmarked; unknown values are ignored. */
export function readFilters(params: URLSearchParams): Filters {
  const d = params.get('difficulty');
  const s = params.get('status');
  return {
    q: params.get('q') ?? '',
    difficulty: DIFFICULTIES.includes(d as Difficulty) ? (d as Difficulty) : 'all',
    status: STATUSES.includes(s as Status) ? (s as Status) : 'all',
    topic: params.get('topic') || 'all',
  };
}

/** The query string for some filters, leaving out the ones not in use. */
export function writeFilters(f: Filters, base?: URLSearchParams): URLSearchParams {
  const out = new URLSearchParams(base);
  const set = (k: string, v: string, unset: string) => (v === unset ? out.delete(k) : out.set(k, v));
  set('q', f.q, '');
  set('difficulty', f.difficulty, 'all');
  set('status', f.status, 'all');
  set('topic', f.topic, 'all');
  return out;
}

export const isFiltered = (f: Filters) =>
  f.q.trim() !== '' || f.difficulty !== 'all' || f.status !== 'all' || f.topic !== 'all';

/**
 * Whether a problem passes the filters. The search matches the title, a topic, or the problem's
 * number ("15" or "#15").
 */
export function matches(p: ProblemRow, progress: Progress | undefined, f: Filters): boolean {
  if (f.difficulty !== 'all' && p.difficulty !== f.difficulty) return false;
  if (f.topic !== 'all' && !p.topics.includes(f.topic)) return false;
  const solved = !!progress?.solved;
  if (f.status === 'solved' && !solved) return false;
  if (f.status === 'unsolved' && solved) return false;
  if (f.status === 'revisit' && !progress?.revisit) return false;
  const q = f.q.trim().toLowerCase();
  if (!q) return true;
  const num = q.replace(/^#/, '');
  if (/^\d+$/.test(num)) return String(p.number) === num;
  return p.title.toLowerCase().includes(q) || p.topics.some((t) => t.toLowerCase().includes(q));
}

export interface Tally {
  solved: number;
  total: number;
}

export interface Counts extends Tally {
  revisit: number;
  byDifficulty: Record<Difficulty, Tally>;
}

export function count(problems: ProblemRow[], progress: Record<string, Progress>): Counts {
  const byDifficulty = Object.fromEntries(DIFFICULTIES.map((d) => [d, { solved: 0, total: 0 }])) as Record<Difficulty, Tally>;
  let solved = 0;
  let revisit = 0;
  for (const p of problems) {
    const pr = progress[p.slug];
    const t = byDifficulty[p.difficulty];
    t.total++;
    if (pr?.solved) {
      solved++;
      t.solved++;
    }
    if (pr?.revisit) revisit++;
  }
  return { solved, total: problems.length, revisit, byDifficulty };
}

export const allProblems = (sheet: Sheet): ProblemRow[] => sheet.sections.flatMap((s) => s.problems);

/** The sheet's topics, most common first, then by name. */
export function sheetTopics(sheet: Sheet): string[] {
  const n = new Map<string, number>();
  for (const p of allProblems(sheet)) for (const t of p.topics) n.set(t, (n.get(t) ?? 0) + 1);
  return [...n.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])).map(([t]) => t);
}
