import { useMemo, useState } from 'react';
import type { RatingPoint } from '../types';
import { fmtDate, niceTicks, Tooltip, useWidth } from './charts';

const H = 200;
const PAD = { top: 12, right: 56, bottom: 24, left: 44 };

/** One platform's contest rating over time. Hover or use ←/→ to read each contest. */
export function RatingChart({ history, color, label }: { history: RatingPoint[]; color: string; label: string }) {
  const [box, width] = useWidth<HTMLDivElement>();
  const [active, setActive] = useState<number | null>(null);
  const W = Math.max(width, 280);

  const geo = useMemo(() => {
    const ratings = history.map((p) => p.rating);
    const ticks = niceTicks(Math.min(...ratings), Math.max(...ratings));
    const y0 = ticks[0];
    const y1 = ticks[ticks.length - 1];
    const t0 = history[0].time;
    const t1 = history[history.length - 1].time;
    const x = (t: number) => PAD.left + (t1 === t0 ? (W - PAD.left - PAD.right) / 2 : ((t - t0) / (t1 - t0)) * (W - PAD.left - PAD.right));
    const y = (r: number) => PAD.top + (1 - (r - y0) / (y1 - y0)) * (H - PAD.top - PAD.bottom);
    const pts = history.map((p) => [x(p.time), y(p.rating)] as const);
    const line = pts.map(([px, py], i) => `${i ? 'L' : 'M'}${px.toFixed(1)},${py.toFixed(1)}`).join('');
    const area = `${line}L${pts[pts.length - 1][0].toFixed(1)},${H - PAD.bottom}L${pts[0][0].toFixed(1)},${H - PAD.bottom}Z`;
    const years: { x: number; label: string }[] = [];
    const firstYear = new Date(t0 * 1000).getUTCFullYear();
    const lastYear = new Date(t1 * 1000).getUTCFullYear();
    const every = Math.max(1, Math.ceil((lastYear - firstYear + 1) / Math.max(1, Math.floor((W - 100) / 60))));
    for (let yr = firstYear + 1; yr <= lastYear; yr += every) {
      years.push({ x: x(Date.UTC(yr, 0, 1) / 1000), label: String(yr) });
    }
    return { ticks, y, pts, line, area, years };
  }, [history, W]);

  if (history.length === 0) return null;
  const last = geo.pts[geo.pts.length - 1];
  const sel = active === null ? null : history[active];
  const selPt = active === null ? null : geo.pts[active];

  const nearest = (clientX: number, el: Element) => {
    const px = clientX - el.getBoundingClientRect().left;
    let best = 0;
    for (let i = 1; i < geo.pts.length; i++) if (Math.abs(geo.pts[i][0] - px) < Math.abs(geo.pts[best][0] - px)) best = i;
    return best;
  };

  return (
    <div className="rating-chart" ref={box}>
      <svg
        width={W}
        height={H}
        role="img"
        tabIndex={0}
        aria-label={`${label} rating over ${history.length} contests, now ${history[history.length - 1].rating}. Use the arrow keys to read each contest.`}
        onPointerMove={(e) => setActive(nearest(e.clientX, e.currentTarget))}
        onPointerLeave={() => setActive(null)}
        onBlur={() => setActive(null)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
            e.preventDefault();
            const d = e.key === 'ArrowLeft' ? -1 : 1;
            setActive((a) => Math.min(history.length - 1, Math.max(0, (a ?? (d < 0 ? history.length : -1)) + d)));
          }
        }}
      >
        {geo.ticks.map((t) => (
          <g key={t}>
            <line className="grid" x1={PAD.left} x2={W - PAD.right} y1={geo.y(t)} y2={geo.y(t)} />
            <text className="axis-label" x={PAD.left - 6} y={geo.y(t) + 4} textAnchor="end">
              {t}
            </text>
          </g>
        ))}
        {geo.years.map((yr) => (
          <text key={yr.label} className="axis-label" x={yr.x} y={H - 6} textAnchor="middle">
            {yr.label}
          </text>
        ))}
        <path d={geo.area} fill={color} opacity={0.1} />
        <path d={geo.line} fill="none" stroke={color} strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" />
        <circle cx={last[0]} cy={last[1]} r={4} fill={color} stroke="var(--panel)" strokeWidth={2} />
        <text className="end-label" x={last[0] + 8} y={last[1] + 4}>
          {history[history.length - 1].rating}
        </text>
        {selPt ? (
          <>
            <line className="crosshair" x1={selPt[0]} x2={selPt[0]} y1={PAD.top} y2={H - PAD.bottom} />
            <circle cx={selPt[0]} cy={selPt[1]} r={4} fill={color} stroke="var(--panel)" strokeWidth={2} />
          </>
        ) : null}
      </svg>
      <Tooltip
        width={W}
        tip={
          sel && selPt
            ? {
                x: selPt[0],
                y: selPt[1],
                content: (
                  <>
                    <strong>{sel.rating}</strong>
                    <span>{sel.contest}</span>
                    <span>
                      {fmtDate(new Date(sel.time * 1000))}
                      {sel.rank ? ` · rank ${sel.rank.toLocaleString('en')}` : ''}
                    </span>
                  </>
                ),
              }
            : null
        }
      />
    </div>
  );
}

/** The same data as a table, newest first. */
export function RatingTable({ history }: { history: RatingPoint[] }) {
  const rows = [...history].reverse();
  return (
    <details className="table-view">
      <summary>Contest history ({history.length})</summary>
      <div className="table-scroll">
        <table>
          <thead>
            <tr>
              <th>Contest</th>
              <th>Date</th>
              <th className="num">Rank</th>
              <th className="num">Rating</th>
              <th className="num">Change</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((p, i) => {
              const prev = rows[i + 1]?.rating;
              const delta = prev === undefined ? null : p.rating - prev;
              return (
                <tr key={`${p.time}-${i}`}>
                  <td>{p.contest}</td>
                  <td>{fmtDate(new Date(p.time * 1000))}</td>
                  <td className="num">{p.rank?.toLocaleString('en') ?? '–'}</td>
                  <td className="num">{p.rating}</td>
                  <td className={`num ${delta === null ? '' : delta >= 0 ? 'up' : 'down'}`}>
                    {delta === null ? '–' : `${delta >= 0 ? '▲ +' : '▼ '}${delta}`}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </details>
  );
}
