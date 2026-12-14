import { useEffect, useRef, useState, type ReactNode } from 'react';

/** Platform identity colors: fixed per platform everywhere (validated pair, see site.css). */
export const PLATFORM_COLOR = { codeforces: 'var(--series-1)', leetcode: 'var(--series-2)' } as const;

/** Width of an element, kept current with a ResizeObserver. */
export function useWidth<T extends HTMLElement>(): [React.RefObject<T | null>, number] {
  const ref = useRef<T>(null);
  const [width, setWidth] = useState(0);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(() => setWidth(el.clientWidth));
    ro.observe(el);
    setWidth(el.clientWidth);
    return () => ro.disconnect();
  }, []);
  return [ref, width];
}

export interface TipState {
  x: number;
  y: number;
  content: ReactNode;
}

/** A tooltip positioned inside a relatively positioned chart box; flips left near the right edge. */
export function Tooltip({ tip, width }: { tip: TipState | null; width: number }) {
  if (!tip) return null;
  const left = tip.x > width - 180 ? undefined : tip.x + 12;
  const right = tip.x > width - 180 ? width - tip.x + 12 : undefined;
  return (
    <div className="viz-tip" role="status" style={{ left, right, top: Math.max(0, tip.y - 8) }}>
      {tip.content}
    </div>
  );
}

/** "Nice" axis ticks covering [lo, hi] as tightly as possible with at most `maxTicks` ticks. */
export function niceTicks(lo: number, hi: number, maxTicks = 7): number[] {
  if (hi <= lo) hi = lo + 1;
  for (let mag = 10 ** Math.floor(Math.log10((hi - lo) / maxTicks)); ; mag *= 10) {
    for (const m of [1, 2, 2.5, 5]) {
      const step = m * mag;
      const start = Math.floor(lo / step) * step;
      const end = Math.ceil(hi / step) * step;
      if ((end - start) / step + 1 <= maxTicks) {
        const ticks: number[] = [];
        for (let v = start; v <= end + step / 1000; v += step) ticks.push(Math.round(v * 1000) / 1000);
        return ticks;
      }
    }
  }
}

export const fmtDate = (d: Date) => d.toLocaleDateString('en', { year: 'numeric', month: 'short', day: 'numeric', timeZone: 'UTC' });
