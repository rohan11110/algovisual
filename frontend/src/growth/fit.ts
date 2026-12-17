// Which growth rate describes the measured work best. It describes these runs: it is evidence
// about the algorithm, not a proof.

export interface Point {
  n: number;
  steps: number;
}

export interface Growth {
  /** "n²", as after "grows like". */
  name: string;
  /** O(…) for the same rate. */
  order: string;
  at: (n: number) => number;
  /** Typical distance between curve and points, as a part of the value. */
  error: number;
}

interface Rate {
  name: string;
  order: string;
  f: (n: number) => number;
}

const factorial = (n: number): number => (n < 2 ? 1 : n * factorial(n - 1));

/** Slowest first. */
const RATES: Rate[] = [
  { name: 'a constant', order: 'O(1)', f: () => 1 },
  { name: 'log n', order: 'O(log n)', f: (n) => Math.log2(n) },
  { name: '√n', order: 'O(√n)', f: Math.sqrt },
  { name: 'n', order: 'O(n)', f: (n) => n },
  { name: 'n log n', order: 'O(n log n)', f: (n) => n * Math.log2(n) },
  { name: 'n²', order: 'O(n²)', f: (n) => n * n },
  { name: 'n² log n', order: 'O(n² log n)', f: (n) => n * n * Math.log2(n) },
  { name: 'n³', order: 'O(n³)', f: (n) => n ** 3 },
  { name: 'n⁴', order: 'O(n⁴)', f: (n) => n ** 4 },
];

export const MIN_POINTS = 5;
/** A curve further off than this does not describe the points. */
const CLOSE = 0.1;

/** Least squares for a·f(n) + b on relative errors, with neither part negative. */
function line(points: Point[], f: (n: number) => number): { a: number; b: number; error: number } {
  let ff = 0, f1 = 0, f0 = 0, one = 0, o0 = 0;
  for (const p of points) {
    const w = 1 / (p.steps * p.steps);
    const x = f(p.n);
    ff += w * x * x;
    f1 += w * x;
    one += w;
    f0 += w * x * p.steps;
    o0 += w * p.steps;
  }
  const error = (a: number, b: number) => Math.sqrt(points.reduce((s, p) => s + ((a * f(p.n) + b) / p.steps - 1) ** 2, 0) / points.length);
  const det = ff * one - f1 * f1;
  const options = [[f0 / ff, 0], [0, o0 / one]];
  if (Math.abs(det) > 1e-12 * ff * one) options.push([(f0 * one - o0 * f1) / det, (o0 * ff - f0 * f1) / det]);
  const [a, b] = options.filter(([x, y]) => x >= 0 && y >= 0).reduce((p, q) => (error(q[0], q[1]) < error(p[0], p[1]) ? q : p));
  return { a, b, error: error(a, b) };
}

/** The larger sizes: small ones are ruled by the work that does not depend on n. */
function tail(points: Point[]): Point[] {
  const most = points[points.length - 1].n;
  const large = points.filter((p) => p.n >= most / 16);
  // Faster than any power of n: only the last sizes show the rate.
  const first = large[0];
  const last = points[points.length - 1];
  if (last.steps / first.steps > (last.n / first.n) ** 4.5) return points.slice(-5);
  return large.length >= 6 ? large : points.slice(-6);
}

/**
 * Sizes that took less than half the work of a smaller one: the code met its answer early, which
 * says nothing about the rate. They are left out of the curve, and said to be.
 */
export function early(points: Point[]): Point[] {
  let most = 0;
  return points.filter((p) => {
    const lucky = p.steps < most / 2;
    most = Math.max(most, p.steps);
    return lucky;
  });
}

export function fit(all: Point[]): Growth | null {
  const lucky = new Set(early(all));
  if (lucky.size > all.length / 3) return null;
  const known = all.filter((p) => p.steps > 0 && !lucky.has(p));
  if (known.length < MIN_POINTS) return null;
  const points = tail(known);
  const found: Growth[] = RATES.map((r) => {
    const { a, b, error } = line(points, r.f);
    return { name: r.name, order: r.order, at: (n: number) => a * r.f(n) + b, error };
  });
  // With small sizes only, work that multiplies with every step of n is possible too.
  const most = points[points.length - 1].n;
  const least = points[0].n;
  if (most <= 64 && points[points.length - 1].steps > 4 * points[0].steps) {
    const base = growthPerOne(points);
    // Multiplying by more each time is faster than any fixed base: a factorial.
    const speedsUp = growthPerOne(points.slice(-2)) > 1.15 * growthPerOne(points.slice(0, 2));
    if (base > 1.15 && !speedsUp) {
      const f = (n: number) => base ** (n - least);
      const { a, b, error } = line(points, f);
      const round = Math.abs(base - Math.round(base)) < 0.06 ? String(Math.round(base)) : base.toFixed(1);
      found.push({ name: `${round}ⁿ`, order: `O(${round}ⁿ)`, at: (n) => a * f(n) + b, error });
    }
    for (const [name, f] of [['n!', factorial], ['n · n!', (n: number) => n * factorial(n)]] as const) {
      const { a, b, error } = line(points, f);
      found.push({ name, order: `O(${name})`, at: (n) => a * f(n) + b, error });
    }
  }
  const best = Math.min(...found.map((g) => g.error));
  if (best > CLOSE) return null;
  // Among curves that fit about equally well, the slowest-growing one claims the least.
  return found.find((g) => g.error <= best * 1.3 + 0.004)!;
}

function growthPerOne(points: Point[]): number {
  const last = points.slice(-4);
  const a = last[0];
  const b = last[last.length - 1];
  return (b.steps / a.steps) ** (1 / (b.n - a.n));
}

/** What a larger input costs, in words, from the measured points alone. */
export function inWords(all: Point[], growth: Growth | null): string | null {
  const lucky = new Set(early(all));
  const points = all.filter((p) => !lucky.has(p));
  const last = points[points.length - 1];
  if (!last) return null;
  if (growth && /[ⁿ!]/.test(growth.name)) {
    const times = growthPerOne(points);
    return `Making the input one larger multiplies the work by about ${times >= 10 ? Math.round(times) : times.toFixed(1)}.`;
  }
  const half = points.find((p) => p.n * 2 === last.n);
  if (!half || !growth) return null;
  const times = last.steps / half.steps;
  if (times < 1.02) return 'An input twice as large takes the same work.';
  return `An input twice as large takes about ${times.toFixed(1).replace(/\.0$/, '')} times the work (from ${half.n.toLocaleString('en')} to ${last.n.toLocaleString('en')}).`;
}
