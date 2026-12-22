import { useState } from 'react';
import { Link, useLocation } from 'react-router';
import { ApiError } from '../../api';
import { tracker } from '../client';
import type { ProblemDetail } from '../types';

const MAX_CODE = 50 * 1024;

/** Above the visualizer when it was opened from the question tracker: the problem, and saving the solution. */
export function ProblemBar({
  problem,
  code,
  savedCode,
  onSaved,
  solved,
  onSolved,
  signedIn,
  restored,
  onDiscard,
}: {
  problem: ProblemDetail;
  code: string;
  savedCode: string | null;
  onSaved: (code: string | null) => void;
  solved: boolean;
  onSolved: (solved: boolean) => void;
  signedIn: boolean;
  /** The editor opened with code that was never saved, instead of the saved solution. */
  restored: boolean;
  onDiscard: () => void;
}) {
  const location = useLocation();
  const [busy, setBusy] = useState<'code' | 'solved' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const untouched = code === problem.template && savedCode === null;
  const dirty = !untouched && code !== (savedCode ?? problem.template);

  const save = async () => {
    if (new TextEncoder().encode(code).length > MAX_CODE) {
      setError('Code is limited to 50 KB.');
      return;
    }
    setBusy('code');
    setError(null);
    try {
      const p = await tracker.update(problem.slug, { code });
      onSaved(p.code);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setBusy(null);
    }
  };

  const toggleSolved = async () => {
    setBusy('solved');
    setError(null);
    try {
      const p = await tracker.update(problem.slug, { solved: !solved });
      onSolved(p.solved);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="problem-bar">
      <Link to="/questions" className="back" title="Back to the question list">
        ← Questions
      </Link>
      <span className="problem-name">
        {problem.number}. {problem.title}
      </span>
      <span className={`diff ${problem.difficulty.toLowerCase()}`}>{problem.difficulty}</span>
      <span className="muted problem-where">{problem.section}</span>
      <a href={problem.url} target="_blank" rel="noopener noreferrer">
        Problem on LeetCode<span aria-hidden="true"> ↗</span>
      </a>
      <span className="spacer" />
      {restored && dirty ? (
        <span className="muted">
          Your unsaved code was restored.{' '}
          <button className="link" onClick={onDiscard}>
            {savedCode !== null ? 'Use the saved version' : 'Start over'}
          </button>
        </span>
      ) : null}
      {signedIn ? (
        <>
          <span className={`save-state ${error ? 'bad' : 'muted'}`} role="status">
            {error ?? (dirty ? 'Unsaved changes' : savedCode !== null ? 'Saved' : '')}
          </span>
          <button className="small" onClick={save} disabled={busy !== null || !dirty}>
            {busy === 'code' ? 'Saving…' : 'Save to tracker'}
          </button>
          <button className={`small${solved ? ' solved-on' : ''}`} onClick={toggleSolved} disabled={busy !== null} aria-pressed={solved}>
            {solved ? '✓ Solved' : 'Mark solved'}
          </button>
        </>
      ) : (
        <span className="muted">
          <Link to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`}>Sign in</Link> to save
          your solution
        </span>
      )}
    </div>
  );
}
