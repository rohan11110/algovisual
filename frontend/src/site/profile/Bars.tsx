import type { Level } from '../types';

/**
 * Solved per difficulty or rating band. With a known total (LeetCode) each bar is a meter of
 * solved/total; otherwise bars share one scale. Every value is printed, so no hover is needed.
 */
export function LevelBars({ levels, color }: { levels: Level[]; color: string }) {
  const max = Math.max(1, ...levels.map((l) => l.solved));
  return (
    <div className="level-bars">
      {levels.map((l) => {
        const frac = l.total ? l.solved / Math.max(1, l.total) : l.solved / max;
        return (
          <div className="level-row" key={l.name}>
            <span className="level-name">{l.name}</span>
            <span className="meter" style={{ ['--c' as string]: color }}>
              <span style={{ width: `${Math.max(frac > 0 ? 1.5 : 0, frac * 100)}%` }} />
            </span>
            <span className="level-value">
              <strong>{l.solved.toLocaleString('en')}</strong>
              {l.total ? <span className="muted"> / {l.total.toLocaleString('en')}</span> : null}
            </span>
          </div>
        );
      })}
    </div>
  );
}

/** Topics by problems solved; one hue, values printed at the bar ends. */
export function TopicBars({ topics }: { topics: [string, number][] }) {
  const max = Math.max(1, ...topics.map(([, n]) => n));
  return (
    <ol className="topic-bars">
      {topics.map(([name, n]) => (
        <li key={name}>
          <span className="topic-name" title={name}>
            {name}
          </span>
          <span className="topic-track">
            <span style={{ width: `${(n / max) * 100}%` }} />
          </span>
          <span className="topic-value">{n.toLocaleString('en')}</span>
        </li>
      ))}
    </ol>
  );
}

/** Total solved split by platform: a thin segmented bar with a legend that carries the numbers. */
export function SplitBar({ parts }: { parts: { label: string; value: number; color: string }[] }) {
  const total = parts.reduce((s, p) => s + p.value, 0);
  if (parts.length < 2 || total === 0) return null;
  return (
    <div className="split">
      <div className="split-bar" role="img" aria-label={parts.map((p) => `${p.label} ${p.value}`).join(', ')}>
        {parts
          .filter((p) => p.value > 0)
          .map((p) => (
            <span key={p.label} style={{ flex: p.value, background: p.color }} title={`${p.label}: ${p.value}`} />
          ))}
      </div>
      <div className="split-legend">
        {parts.map((p) => (
          <span key={p.label}>
            <i style={{ background: p.color }} /> {p.label} <strong>{p.value.toLocaleString('en')}</strong>
          </span>
        ))}
      </div>
    </div>
  );
}
