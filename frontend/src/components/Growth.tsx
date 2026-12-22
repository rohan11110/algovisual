import { useEffect, useMemo, useRef, useState } from 'react';
import type { Choice } from '../growth/enlarge';
import { early, type Growth as Rate, type Point } from '../growth/fit';
import { choicesFor, measure, type Measured } from '../growth/measure';
import type { Harness } from '../leetcode/harness';
import { niceTicks, Tooltip, useWidth } from '../site/profile/charts';

export interface GrowthState {
  choices: Choice[];
  pick: number;
  running: boolean;
  error: string | null;
  done: Measured | null;
  start: (pick: number) => void;
}

/** The measurement of one run's code. It lives above the tab, so looking at another view keeps it. */
export function useGrowth(code: string | null, harness: Harness, inputText: string): GrowthState {
  const [pick, setPick] = useState(0);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<Measured | null>(null);
  const abort = useRef<AbortController | null>(null);
  const choices = useMemo(() => choicesFor(harness, inputText), [harness, inputText]);

  useEffect(() => {
    setPick(0);
    setDone(null);
    setError(null);
    setRunning(false);
    return () => abort.current?.abort();
  }, [code, inputText]);

  const start = async (which: number) => {
    if (harness.kind !== 'method' || code === null || !choices[which]) return;
    abort.current?.abort();
    const ac = new AbortController();
    abort.current = ac;
    setPick(which);
    setRunning(true);
    setError(null);
    setDone(null);
    try {
      const m = await measure(code, harness, inputText, choices[which], ac.signal);
      if (!ac.signal.aborted) setDone(m);
    } catch (e) {
      if (!ac.signal.aborted) setError((e as Error).message);
    } finally {
      if (!ac.signal.aborted) setRunning(false);
    }
  };
  return { choices, pick, running, error, done, start };
}

const count = (n: number) => n.toLocaleString('en');

/** How the work grows with the input: measured on request, by running the code on larger inputs. */
export function Growth({ state, harness }: { state: GrowthState; harness: Harness }) {
  const { choices, pick, running, error, done, start } = state;
  if (choices.length === 0) {
    return (
      <section className="stage growth">
        <p>
          {harness.kind === 'method'
            ? 'None of the inputs of this method can be made larger.'
            : 'This works for code written as one method, as on LeetCode: the visualizer then knows its inputs and can make them larger.'}
        </p>
      </section>
    );
  }
  return (
    <section className="stage growth">
      <div className="growth-head">
        <label>
          Make larger{' '}
          <select value={pick} disabled={running} onChange={(e) => start(Number(e.target.value))}>
            {choices.map((c, i) => (
              <option key={c.names.join()} value={i}>
                {c.names.join(' and ')}
              </option>
            ))}
          </select>
        </label>
        <button className="primary" onClick={() => start(pick)} disabled={running}>
          {running ? 'Measuring…' : done ? 'Measure again' : 'Measure'}
        </button>
      </div>
      {error ? <div className="banner error">{error}</div> : null}
      {!done && !running && !error ? (
        <p className="muted">Runs your code on larger and larger versions of your example and counts the steps each one takes.</p>
      ) : null}
      {done ? <Result m={done} /> : null}
    </section>
  );
}

function Result({ m }: { m: Measured }) {
  const { points, growth } = m;
  const lucky = early(points);
  return (
    <>
      <div className="growth-answer">
        {points.length < 2 ? (
          <strong>Too few sizes finished to show growth</strong>
        ) : growth ? (
          <>
            <strong>{growth.order === 'O(1)' ? 'The work stays the same' : `The work grows like ${growth.name}`}</strong>
            <span className="muted">measured, consistent with {growth.order}</span>
          </>
        ) : (
          <strong>{points.length < 5 ? 'Too few sizes finished to name the growth' : 'No simple growth rate fits these measurements'}</strong>
        )}
      </div>
      {m.words ? <p>{m.words}</p> : null}
      {points.length > 1 ? <Chart points={points} growth={growth} /> : null}
      {m.stopped ? <p className="muted">{m.stopped}</p> : null}
      <ul className="growth-notes">
        <li>
          Made larger from your example: {m.grown.join(', ')}.{m.kept.length > 0 ? ` Kept as they were: ${m.kept.join(', ')}.` : ''}
        </li>
        {lucky.length > 0 ? (
          <li>
            {lucky.length === 1 ? 'One size' : `${lucky.length} sizes`} (n = {lucky.slice(0, 6).map((p) => count(p.n)).join(', ')}
            {lucky.length > 6 ? ', …' : ''}) finished early because the answer came up at once, so the curve leaves {lucky.length === 1 ? 'it' : 'them'} out.
          </li>
        ) : null}
        <li>A step is a line that runs, or a loop going round. This shows these inputs, which may be easy ones: it is not a proof of the worst case.</li>
        {m.hidden.length > 0 ? (
          <li className="warn">
            Not counted: the work inside {m.hidden.join(', ')}. Each call counts as one step, so the real cost can be higher.
            {m.hidden.some((x) => /sort$/.test(x)) ? ' Sorting n elements takes about n log n by itself.' : ''}
          </li>
        ) : null}
      </ul>
      {points.length > 0 ? (
        <details className="table-view">
          <summary>Show as a table</summary>
          <div className="table-scroll">
            <table>
              <thead>
                <tr>
                  <th className="num">n</th>
                  <th className="num">Steps</th>
                </tr>
              </thead>
              <tbody>
                {points.map((p) => (
                  <tr key={p.n}>
                    <td className="num">{count(p.n)}</td>
                    <td className="num">{count(p.steps)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </details>
      ) : null}
    </>
  );
}

const H = 240;
const PAD = { top: 16, right: 84, bottom: 40, left: 60 };
const short = new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 1 });

/** Measured points, with the fitted curve as a reference. Hover or use ←/→ to read a size. */
function Chart({ points, growth }: { points: Point[]; growth: Rate | null }) {
  const [box, width] = useWidth<HTMLDivElement>();
  const [active, setActive] = useState<number | null>(null);
  const W = Math.max(width, 280);
  const last = points[points.length - 1];

  const geo = useMemo(() => {
    const ticks = niceTicks(0, Math.max(...points.map((p) => p.steps), growth?.at(last.n) ?? 0), 6);
    const top = ticks[ticks.length - 1];
    const x = (n: number) => PAD.left + (n / last.n) * (W - PAD.left - PAD.right);
    const y = (s: number) => PAD.top + (1 - s / top) * (H - PAD.top - PAD.bottom);
    const from = points[0].n;
    const curve = growth
      ? Array.from({ length: 81 }, (_, i) => from + ((last.n - from) * i) / 80)
          // Factorials exist for whole numbers only.
          .map((n) => (growth.name.includes('!') ? Math.round(n) : n))
          .map((n, i) => `${i ? 'L' : 'M'}${x(n).toFixed(1)},${y(Math.max(0, growth.at(n))).toFixed(1)}`)
          .join('')
      : null;
    const sizes = niceTicks(0, last.n, Math.max(3, Math.floor(W / 90))).filter((t) => t <= last.n && Number.isInteger(t));
    return { ticks, sizes, x, y, curve };
  }, [points, growth, last, W]);

  const nearest = (clientX: number, el: Element) => {
    const px = clientX - el.getBoundingClientRect().left;
    return points.reduce((best, p, i) => (Math.abs(geo.x(p.n) - px) < Math.abs(geo.x(points[best].n) - px) ? i : best), 0);
  };
  const sel = active === null ? null : points[active];

  return (
    <div className="rating-chart" ref={box}>
      <svg
        width={W}
        height={H}
        role="img"
        tabIndex={0}
        aria-label={`Steps for ${points.length} input sizes, from ${count(points[0].steps)} at n = ${points[0].n} to ${count(last.steps)} at n = ${count(last.n)}. Use the arrow keys to read each size.`}
        onPointerMove={(e) => setActive(nearest(e.clientX, e.currentTarget))}
        onPointerLeave={() => setActive(null)}
        onBlur={() => setActive(null)}
        onKeyDown={(e) => {
          if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
          e.preventDefault();
          e.stopPropagation(); // the arrow keys also step through the program
          const d = e.key === 'ArrowLeft' ? -1 : 1;
          setActive((a) => Math.min(points.length - 1, Math.max(0, (a ?? (d < 0 ? points.length : -1)) + d)));
        }}
      >
        {geo.ticks.map((t) => (
          <g key={t}>
            <line className="grid" x1={PAD.left} x2={W - PAD.right} y1={geo.y(t)} y2={geo.y(t)} />
            <text className="axis-label" x={PAD.left - 6} y={geo.y(t) + 4} textAnchor="end">
              {short.format(t)}
            </text>
          </g>
        ))}
        {geo.sizes.map((t) => (
          <text key={t} className="axis-label" x={geo.x(t)} y={H - PAD.bottom + 16} textAnchor="middle">
            {count(t)}
          </text>
        ))}
        <text className="axis-label" x={PAD.left} y={PAD.top - 5}>
          steps
        </text>
        <text className="axis-label" x={(PAD.left + W - PAD.right) / 2} y={H - 6} textAnchor="middle">
          size of the input (n)
        </text>
        {sel ? <line className="crosshair" x1={geo.x(sel.n)} x2={geo.x(sel.n)} y1={PAD.top} y2={H - PAD.bottom} /> : null}
        {geo.curve && growth ? (
          <>
            <path d={geo.curve} className="growth-fit" />
            <text className="end-label" x={W - PAD.right + 10} y={geo.y(growth.at(last.n)) + 4}>
              {growth.order === 'O(1)' ? 'constant' : `like ${growth.name}`}
            </text>
          </>
        ) : null}
        {points.map((p, i) => (
          <circle key={p.n} cx={geo.x(p.n)} cy={geo.y(p.steps)} r={i === active ? 5 : 4} fill="var(--series-1)" stroke="var(--panel)" strokeWidth={2} />
        ))}
      </svg>
      <Tooltip
        width={W}
        tip={
          sel
            ? {
                x: geo.x(sel.n),
                y: geo.y(sel.steps),
                content: (
                  <>
                    <strong>{count(sel.steps)} steps</strong>
                    <span>n = {count(sel.n)}</span>
                  </>
                ),
              }
            : null
        }
      />
    </div>
  );
}
