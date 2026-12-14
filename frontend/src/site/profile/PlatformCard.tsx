import { useState } from 'react';
import { ApiError } from '../../api';
import { profiles } from '../client';
import { PLATFORM_LABEL, type PlatformView } from '../types';
import { compact } from './aggregate';
import { LevelBars } from './Bars';
import { PLATFORM_COLOR } from './charts';
import { RatingChart, RatingTable } from './RatingChart';

export function ago(iso: string | null): string {
  if (!iso) return 'never';
  const s = Math.max(0, (Date.now() - new Date(iso).getTime()) / 1000);
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.floor(s / 60)} min ago`;
  if (s < 86400) return `${Math.floor(s / 3600)} h ago`;
  return `${Math.floor(s / 86400)} d ago`;
}

interface Props {
  view: PlatformView;
  owner: boolean;
  onChange: () => void;
}

/** One linked platform: who, rating, solved by level, rating history. */
export function PlatformCard({ view, owner, onChange }: Props) {
  const [busy, setBusy] = useState<'refresh' | 'remove' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const s = view.stats;
  const color = PLATFORM_COLOR[view.platform];
  const label = PLATFORM_LABEL[view.platform];

  const act = async (what: 'refresh' | 'remove') => {
    if (what === 'remove' && !window.confirm(`Remove ${label} (${view.handle}) from your profile?`)) return;
    setBusy(what);
    setError(null);
    try {
      if (what === 'refresh') await profiles.refresh(view.platform);
      else await profiles.unlink(view.platform);
      onChange();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setBusy(null);
    }
  };

  const c = s?.contest;
  return (
    <section className="card platform-card" aria-label={label}>
      <header className="platform-head">
        <span className="platform-dot" style={{ background: color }} aria-hidden="true" />
        <div className="platform-who">
          <div className="platform-name">{label}</div>
          <a href={s?.profileUrl ?? '#'} target="_blank" rel="noreferrer noopener" className="handle">
            @{view.handle} ↗
          </a>
        </div>
        <div className="spacer" />
        <span className="muted small" title={view.syncedAt ?? ''}>
          Updated {ago(view.syncedAt)}
        </span>
        {owner ? (
          <>
            <button className="small" onClick={() => act('refresh')} disabled={busy !== null}>
              {busy === 'refresh' ? 'Refreshing…' : 'Refresh'}
            </button>
            <button className="small ghost" onClick={() => act('remove')} disabled={busy !== null} aria-label={`Remove ${label}`}>
              Remove
            </button>
          </>
        ) : null}
      </header>
      {error ? <div className="banner error small">{error}</div> : null}
      {view.syncError ? <div className="banner warn small">Last update failed: {view.syncError}</div> : null}
      {!s ? (
        <p className="muted">No data yet.</p>
      ) : (
        <>
          <div className="platform-figures">
            <Figure label="Solved" value={compact(s.solved)} />
            {c?.rating != null ? <Figure label="Rating" value={String(c.rating)} sub={c.title ?? undefined} /> : null}
            {c?.maxRating != null ? <Figure label="Max rating" value={String(c.maxRating)} /> : null}
            {c ? <Figure label="Contests" value={String(c.attended)} /> : null}
            {s.ranking ? <Figure label="Global rank" value={compact(s.ranking)} /> : null}
            {c?.topPercentage != null ? <Figure label="Contest top" value={`${c.topPercentage}%`} /> : null}
          </div>
          <h4>{view.platform === 'leetcode' ? 'Solved by difficulty' : 'Solved by problem rating'}</h4>
          <LevelBars levels={s.levels} color={color} />
          {c && c.history.length > 1 ? (
            <>
              <h4>Contest rating</h4>
              <RatingChart history={c.history} color={color} label={label} />
              <RatingTable history={c.history} />
            </>
          ) : null}
          {s.badges.length > 0 ? (
            <>
              <h4>Badges</h4>
              <ul className="badges">
                {s.badges.map((b, i) => (
                  <li key={`${b.name}${i}`} title={b.name}>
                    {b.icon ? <img src={b.icon} alt="" referrerPolicy="no-referrer" loading="lazy" /> : null}
                    <span>{b.name}</span>
                  </li>
                ))}
              </ul>
            </>
          ) : null}
        </>
      )}
    </section>
  );
}

function Figure({ label, value, sub }: { label: string; value: string; sub?: string }) {
  return (
    <div className="figure">
      <div className="figure-label">{label}</div>
      <div className="figure-value">{value}</div>
      {sub ? <div className="figure-sub">{sub}</div> : null}
    </div>
  );
}
