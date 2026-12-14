import { useState } from 'react';
import { ApiError } from '../../api';
import { profiles } from '../client';
import { PLATFORM_LABEL, type Platform } from '../types';
import { PLATFORM_COLOR } from './charts';

const HINT: Record<Platform, string> = {
  leetcode: 'Your LeetCode username, from leetcode.com/u/<username>',
  codeforces: 'Your Codeforces handle, from codeforces.com/profile/<handle>',
};

/** Adds a platform username to the signed-in user's profile. */
export function LinkPlatform({ platform, onLinked }: { platform: Platform; onLinked: () => void }) {
  const [handle, setHandle] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const label = PLATFORM_LABEL[platform];

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!handle.trim()) return;
    setBusy(true);
    setError(null);
    try {
      await profiles.link(platform, handle);
      setHandle('');
      onLinked();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="card link-platform" onSubmit={submit}>
      <label htmlFor={`link-${platform}`}>
        <span className="platform-dot" style={{ background: PLATFORM_COLOR[platform] }} aria-hidden="true" />
        Add {label}
      </label>
      <div className="row">
        <input
          id={`link-${platform}`}
          value={handle}
          onChange={(e) => setHandle(e.target.value)}
          placeholder={`${label} username`}
          autoComplete="off"
          spellCheck={false}
          disabled={busy}
        />
        <button className="primary" disabled={busy || !handle.trim()}>
          {busy ? 'Fetching…' : 'Add'}
        </button>
      </div>
      <div className="hint">
        {busy ? `Fetching your ${label} stats${platform === 'codeforces' ? ' (Codeforces takes up to 10 s)' : ''}…` : HINT[platform]}
      </div>
      {error ? <div className="banner error small">{error}</div> : null}
    </form>
  );
}
