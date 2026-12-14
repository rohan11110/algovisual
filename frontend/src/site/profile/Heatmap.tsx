import { useMemo, useState } from 'react';
import { heatGrid } from './aggregate';
import { fmtDate, Tooltip, useWidth, type TipState } from './charts';

const GAP = 3;
const LEFT = 28;
const TOP = 16;
const DAY_LABELS: [number, string][] = [[1, 'Mon'], [3, 'Wed'], [5, 'Fri']];

/** Submissions per day over the last year, all platforms together. */
export function Heatmap({ calendar, today }: { calendar: Map<string, number>; today: Date }) {
  const grid = useMemo(() => heatGrid(calendar, today), [calendar, today]);
  const [box, width] = useWidth<HTMLDivElement>();
  const [tip, setTip] = useState<TipState | null>(null);
  // Cells grow to fill the card (11–16 px); narrow screens scroll instead.
  const CELL = Math.max(11, Math.min(16, Math.floor((width - LEFT) / Math.max(1, grid.weeks)) - GAP));
  const w = LEFT + grid.weeks * (CELL + GAP);
  const h = TOP + 7 * (CELL + GAP);
  const total = grid.cells.reduce((s, c) => s + c.count, 0);
  const busiest = grid.cells.reduce((b, c) => (c.count > b.count ? c : b), grid.cells[0]);

  return (
    <div className="heatmap" ref={box}>
      <div className="heatmap-scroll">
        <svg
          width={w}
          height={h}
          role="img"
          aria-label={`${total} submissions in the last year${busiest?.count ? `; busiest day ${busiest.day} with ${busiest.count}` : ''}`}
          onPointerLeave={() => setTip(null)}
        >
          {grid.months.map((m) => (
            <text key={`${m.col}${m.label}`} x={LEFT + m.col * (CELL + GAP)} y={10} className="axis-label">
              {m.label}
            </text>
          ))}
          {DAY_LABELS.map(([row, label]) => (
            <text key={label} x={0} y={TOP + row * (CELL + GAP) + CELL - 2} className="axis-label">
              {label}
            </text>
          ))}
          {grid.cells.map((c) => (
            <rect
              key={c.day}
              className={`heat-cell l${c.level}`}
              x={LEFT + c.col * (CELL + GAP)}
              y={TOP + c.row * (CELL + GAP)}
              width={CELL}
              height={CELL}
              rx={2}
              onPointerEnter={(e) => {
                const scroller = e.currentTarget.ownerSVGElement!.parentElement as HTMLElement;
                const r = scroller.getBoundingClientRect();
                const cell = e.currentTarget.getBoundingClientRect();
                setTip({
                  x: cell.left - r.left + scroller.scrollLeft + CELL,
                  y: cell.top - r.top,
                  content: (
                    <>
                      <strong>{c.count === 0 ? 'No' : c.count} submission{c.count === 1 ? '' : 's'}</strong>
                      <span>{fmtDate(new Date(`${c.day}T00:00:00Z`))}</span>
                    </>
                  ),
                });
              }}
            />
          ))}
        </svg>
        <Tooltip tip={tip} width={width} />
      </div>
      <div className="heat-legend" aria-hidden="true">
        <span>Less</span>
        {[0, 1, 2, 3, 4].map((l) => (
          <svg key={l} width={11} height={11}>
            <rect className={`heat-cell l${l}`} width={11} height={11} rx={2} />
          </svg>
        ))}
        <span>More</span>
      </div>
    </div>
  );
}
