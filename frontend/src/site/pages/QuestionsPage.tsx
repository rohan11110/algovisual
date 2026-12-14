import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../api';
import { useAuth } from '../auth';
import { profiles, tracker } from '../client';
import {
  allProblems,
  count,
  DIFFICULTIES,
  isFiltered,
  matches,
  NO_FILTERS,
  readFilters,
  sheetTopics,
  writeFilters,
  type Filters,
  type Tally,
} from '../tracker/progress';
import type { PlatformView, ProblemRow, Progress, ProgressUpdate, Sheet, SheetSummary } from '../types';

const MAX_NOTE = 2000;
const EMPTY: Progress = {
  solved: false,
  solvedAt: null,
  source: null,
  revisit: false,
  note: null,
  hasCode: false,
  code: null,
  updatedAt: null,
};

const message = (e: unknown) => (e instanceof ApiError ? e.message : String(e));

export function QuestionsPage() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [params, setParams] = useSearchParams();
  // Filters live here and are mirrored into the URL, so a filtered list can be bookmarked. Reading them
  // back from the URL on every change would lose keystrokes: URL updates are applied asynchronously.
  const [filters, setFilters] = useState<Filters>(() => readFilters(params));
  useEffect(() => {
    const next = writeFilters(filters, params);
    if (next.toString() !== params.toString()) setParams(next, { replace: true });
  }, [filters, params, setParams]);

  const [sheets, setSheets] = useState<SheetSummary[] | null>(null);
  const [sheet, setSheet] = useState<Sheet | null>(null);
  // null until known, so the list never shows a moment of "nothing solved".
  const [progress, setProgress] = useState<Record<string, Progress> | null>(null);
  const [leetcode, setLeetcode] = useState<PlatformView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [rowError, setRowError] = useState<string | null>(null);
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [noteOpen, setNoteOpen] = useState<string | null>(null);
  const sheetId = params.get('sheet') ?? sheets?.[0]?.id ?? null;

  useEffect(() => {
    document.title = 'Questions · AlgoTrack';
    tracker.sheets().then(setSheets, (e) => setError(message(e)));
  }, []);

  useEffect(() => {
    if (!sheetId) return;
    setSheet(null);
    tracker.sheet(sheetId).then(setSheet, (e) => setError(message(e)));
  }, [sheetId]);

  const loadProgress = useCallback(async (): Promise<Record<string, Progress> | null> => {
    if (user === undefined) return null; // still checking the session
    if (!user) {
      setProgress({});
      return null;
    }
    try {
      const p = await tracker.progress();
      setProgress(p);
      return p;
    } catch (e) {
      setError(message(e));
      return null;
    }
  }, [user]);

  useEffect(() => {
    void loadProgress();
  }, [loadProgress]);

  // Whether LeetCode is linked, for the sync button.
  useEffect(() => {
    if (!user) {
      setLeetcode(null);
      return;
    }
    profiles
      .get(user.username)
      .then((p) => setLeetcode(p.platforms.find((v) => v.platform === 'leetcode') ?? null))
      .catch(() => setLeetcode(null));
  }, [user]);

  const signIn = () => navigate(`/login?next=${encodeURIComponent(location.pathname + location.search)}`);

  /** Applies a change at once and saves it; puts the old state back if saving fails. */
  const update = async (slug: string, change: ProgressUpdate) => {
    if (!user) {
      signIn();
      return;
    }
    const before = progress?.[slug];
    const cur = before ?? EMPTY;
    const now = new Date().toISOString();
    const optimistic: Progress = {
      ...cur,
      ...(change.solved === undefined
        ? {}
        : change.solved
          ? { solved: true, solvedAt: cur.solvedAt ?? now, source: cur.source ?? 'manual' }
          : { solved: false, solvedAt: null, source: null }),
      ...(change.revisit === undefined ? {} : { revisit: change.revisit }),
      ...(change.note === undefined ? {} : { note: change.note.trim() ? change.note : null }),
    };
    setProgress((p) => ({ ...p, [slug]: optimistic }));
    setRowError(null);
    try {
      const saved = await tracker.update(slug, change);
      setProgress((p) => ({ ...p, [slug]: { ...saved, code: null } }));
      return true;
    } catch (e) {
      setProgress((p) => {
        const next = { ...p };
        if (before) next[slug] = before;
        else delete next[slug];
        return next;
      });
      setRowError(`Could not save: ${message(e)}`);
      return false;
    }
  };

  if (error) {
    return (
      <div className="page narrow">
        <div className="card empty">
          <h2>Could not load the questions</h2>
          <p className="muted">{error}</p>
        </div>
      </div>
    );
  }
  if (!sheet || progress === null) return <div className="page loading">Loading questions…</div>;

  return (
    <QuestionsView
      sheet={sheet}
      sheets={sheets ?? []}
      onSheet={(id) => setParams(writeFilters(filters, new URLSearchParams({ sheet: id })))}
      progress={progress}
      signedIn={!!user}
      authPending={user === undefined}
      leetcode={leetcode}
      onSynced={async (view) => {
        setLeetcode(view);
        return loadProgress();
      }}
      filters={filters}
      onFilters={setFilters}
      collapsed={collapsed}
      onCollapse={(title) =>
        setCollapsed((c) => {
          const n = new Set(c);
          if (n.has(title)) n.delete(title);
          else n.add(title);
          return n;
        })
      }
      noteOpen={noteOpen}
      onNoteOpen={setNoteOpen}
      onUpdate={update}
      rowError={rowError}
      signInPath={`/login?next=${encodeURIComponent(location.pathname + location.search)}`}
    />
  );
}

interface ViewProps {
  sheet: Sheet;
  sheets: SheetSummary[];
  onSheet: (id: string) => void;
  progress: Record<string, Progress>;
  signedIn: boolean;
  authPending: boolean;
  leetcode: PlatformView | null;
  onSynced: (view: PlatformView) => Promise<Record<string, Progress> | null>;
  filters: Filters;
  onFilters: (f: Filters) => void;
  collapsed: Set<string>;
  onCollapse: (title: string) => void;
  noteOpen: string | null;
  onNoteOpen: (slug: string | null) => void;
  onUpdate: (slug: string, change: ProgressUpdate) => Promise<boolean | undefined>;
  rowError: string | null;
  signInPath: string;
}

function QuestionsView(props: ViewProps) {
  const { sheet, progress, filters } = props;
  const problems = useMemo(() => allProblems(sheet), [sheet]);
  const counts = useMemo(() => count(problems, progress), [problems, progress]);
  const topics = useMemo(() => sheetTopics(sheet), [sheet]);
  const filtered = isFiltered(filters);
  const sections = sheet.sections
    .map((s) => ({ ...s, shown: s.problems.filter((p) => matches(p, progress[p.slug], filters)) }))
    .filter((s) => s.shown.length > 0);
  const shown = sections.reduce((n, s) => n + s.shown.length, 0);

  return (
    <div className="page questions">
      <header className="q-header">
        <div>
          <h1>{sheet.title}</h1>
          <p className="muted">{sheet.description}</p>
        </div>
        {props.sheets.length > 1 ? (
          <label className="q-sheet-pick">
            Sheet
            <select value={sheet.id} onChange={(e) => props.onSheet(e.target.value)}>
              {props.sheets.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.title} ({s.problems})
                </option>
              ))}
            </select>
          </label>
        ) : null}
      </header>

      <div className="kpis q-kpis">
        <div className="kpi hero">
          <div className="kpi-label">Solved</div>
          <div className="kpi-value">
            {counts.solved} <span className="kpi-unit">/ {counts.total}</span>
          </div>
          <Meter tally={counts} label="Solved in this sheet" />
          <div className="kpi-sub">
            {counts.revisit > 0 ? `${counts.revisit} starred to revisit` : 'Star a problem to revisit it later'}
          </div>
        </div>
        {DIFFICULTIES.map((d) => {
          const t = counts.byDifficulty[d];
          return (
            <div className="kpi" key={d}>
              <div className="kpi-label">
                <span className={`diff ${d.toLowerCase()}`}>{d}</span>
              </div>
              <div className="kpi-value">
                {t.solved} <span className="kpi-unit">/ {t.total}</span>
              </div>
              <Meter tally={t} label={`${d} solved`} />
            </div>
          );
        })}
      </div>

      {props.authPending ? null : props.signedIn ? (
        <SyncBar leetcode={props.leetcode} onSynced={props.onSynced} progress={progress} />
      ) : (
        <div className="banner info q-signin">
          Browse and visualize freely. <Link to={props.signInPath}>Sign in</Link> or{' '}
          <Link to={props.signInPath.replace('/login', '/signup')}>create an account</Link> to tick off problems, star
          them for revision and keep notes.
        </div>
      )}

      <div className="q-filters" role="search">
        <input
          type="search"
          placeholder="Search title, topic or number"
          aria-label="Search problems"
          value={filters.q}
          onChange={(e) => props.onFilters({ ...filters, q: e.target.value })}
        />
        <select
          aria-label="Difficulty"
          value={filters.difficulty}
          onChange={(e) => props.onFilters({ ...filters, difficulty: e.target.value as Filters['difficulty'] })}
        >
          <option value="all">All difficulties</option>
          {DIFFICULTIES.map((d) => (
            <option key={d}>{d}</option>
          ))}
        </select>
        <select
          aria-label="Status"
          value={filters.status}
          onChange={(e) => props.onFilters({ ...filters, status: e.target.value as Filters['status'] })}
        >
          <option value="all">Any status</option>
          <option value="solved">Solved</option>
          <option value="unsolved">Not solved</option>
          <option value="revisit">Starred</option>
        </select>
        <select
          aria-label="Topic"
          value={filters.topic}
          onChange={(e) => props.onFilters({ ...filters, topic: e.target.value })}
        >
          <option value="all">All topics</option>
          {topics.map((t) => (
            <option key={t}>{t}</option>
          ))}
        </select>
        {filtered ? (
          <>
            <span className="muted">
              {shown} of {counts.total}
            </span>
            <button className="small ghost" onClick={() => props.onFilters(NO_FILTERS)}>
              Clear filters
            </button>
          </>
        ) : null}
      </div>

      {props.rowError ? (
        <div className="banner error" role="alert">
          {props.rowError}
        </div>
      ) : null}

      {sections.length === 0 ? (
        <div className="card empty">
          <p className="muted">No problems match these filters.</p>
        </div>
      ) : (
        sections.map((s) => {
          const tally = count(s.problems, progress);
          // While filtering, every section with a match is open.
          const open = filtered || !props.collapsed.has(s.title);
          return (
            <section className="card q-section" key={s.title}>
              <button
                className="q-section-head"
                aria-expanded={open}
                onClick={() => props.onCollapse(s.title)}
                disabled={filtered}
              >
                <span className="q-caret" aria-hidden="true">
                  {open ? '▾' : '▸'}
                </span>
                <h2>{s.title}</h2>
                <span className="spacer" />
                <Meter tally={tally} label={`${s.title} solved`} />
                <span className="q-tally">
                  <strong>{tally.solved}</strong> / {tally.total}
                </span>
              </button>
              {open ? (
                <ul className="q-list">
                  {s.shown.map((p) => (
                    <ProblemItem
                      key={p.slug}
                      problem={p}
                      progress={progress[p.slug]}
                      disabled={props.authPending}
                      noteOpen={props.noteOpen === p.slug}
                      onNoteOpen={(o) => props.onNoteOpen(o ? p.slug : null)}
                      onUpdate={(c) => props.onUpdate(p.slug, c)}
                    />
                  ))}
                </ul>
              ) : null}
            </section>
          );
        })
      )}
    </div>
  );
}

function Meter({ tally, label }: { tally: Tally; label: string }) {
  const pct = tally.total ? (tally.solved / tally.total) * 100 : 0;
  return (
    <span
      className="meter q-meter"
      role="progressbar"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={tally.total}
      aria-valuenow={tally.solved}
      style={{ ['--c' as string]: 'var(--accent)' }}
    >
      <span style={{ width: `${pct > 0 ? Math.max(2, pct) : 0}%` }} />
    </span>
  );
}

const fmtDate = (iso: string) => new Date(iso).toLocaleDateString('en', { day: 'numeric', month: 'short', year: 'numeric' });

function ProblemItem({
  problem: p,
  progress,
  disabled,
  noteOpen,
  onNoteOpen,
  onUpdate,
}: {
  problem: ProblemRow;
  progress: Progress | undefined;
  disabled: boolean;
  noteOpen: boolean;
  onNoteOpen: (open: boolean) => void;
  onUpdate: (c: ProgressUpdate) => Promise<boolean | undefined>;
}) {
  const solved = !!progress?.solved;
  const starred = !!progress?.revisit;
  const solvedTitle =
    solved && progress?.solvedAt
      ? `Solved ${fmtDate(progress.solvedAt)}${progress.source === 'leetcode' ? ', ticked from LeetCode' : ''}`
      : 'Mark as solved';
  return (
    <li className={`q-item${solved ? ' solved' : ''}`}>
      <div className="q-row">
        <input
          type="checkbox"
          checked={solved}
          disabled={disabled}
          onChange={(e) => void onUpdate({ solved: e.target.checked })}
          aria-label={`Solved: ${p.title}`}
          title={solvedTitle}
        />
        <span className="q-num">{p.number}.</span>
        <div className="q-title">
          <a href={p.url} target="_blank" rel="noopener noreferrer">
            {p.title}
            <span className="sr-only"> (opens LeetCode)</span>
            <span aria-hidden="true" className="ext">
              ↗
            </span>
          </a>
          <div className="q-topics">{p.topics.join(' · ')}</div>
          {progress?.note && !noteOpen ? (
            <button className="q-note-preview" onClick={() => onNoteOpen(true)} title="Edit note">
              {progress.note}
            </button>
          ) : null}
        </div>
        <span className={`diff ${p.difficulty.toLowerCase()}`}>{p.difficulty}</span>
        <div className="q-actions">
          {solved && progress?.source === 'leetcode' ? (
            <span className="q-synced" title={solvedTitle}>
              LeetCode
            </span>
          ) : null}
          <button
            className={`icon${starred ? ' on' : ''}`}
            aria-pressed={starred}
            aria-label={`Star ${p.title} to revisit`}
            title={starred ? 'Starred to revisit' : 'Star to revisit'}
            disabled={disabled}
            onClick={() => void onUpdate({ revisit: !starred })}
          >
            {starred ? '★' : '☆'}
          </button>
          <button
            className={`icon${progress?.note ? ' on' : ''}`}
            aria-expanded={noteOpen}
            aria-label={`Note for ${p.title}`}
            title={progress?.note ? 'Edit note' : 'Add a note'}
            disabled={disabled}
            onClick={() => onNoteOpen(!noteOpen)}
          >
            ✎
          </button>
          <Link
            className="button small"
            to={`/visualize?problem=${encodeURIComponent(p.slug)}`}
            title={progress?.hasCode ? 'Open your saved solution in the visualizer' : 'Write and step through a solution'}
          >
            Visualize{progress?.hasCode ? ' •' : ''}
          </Link>
        </div>
      </div>
      {noteOpen ? (
        <NoteEditor
          initial={progress?.note ?? ''}
          onCancel={() => onNoteOpen(false)}
          onSave={async (note) => {
            if (await onUpdate({ note })) onNoteOpen(false);
          }}
        />
      ) : null}
    </li>
  );
}

function NoteEditor({
  initial,
  onSave,
  onCancel,
}: {
  initial: string;
  onSave: (note: string) => Promise<void>;
  onCancel: () => void;
}) {
  const [text, setText] = useState(initial);
  const [busy, setBusy] = useState(false);
  const save = async (value: string) => {
    setBusy(true);
    await onSave(value);
    setBusy(false);
  };
  return (
    <form
      className="q-note"
      onSubmit={(e) => {
        e.preventDefault();
        void save(text);
      }}
    >
      <textarea
        value={text}
        onChange={(e) => setText(e.target.value)}
        maxLength={MAX_NOTE}
        rows={3}
        autoFocus
        placeholder="The idea, the trick you missed, the complexity…"
        aria-label="Note"
        onKeyDown={(e) => {
          if (e.key === 'Escape') onCancel();
        }}
      />
      <div className="q-note-actions">
        <span className="muted small">
          {text.length} / {MAX_NOTE}
        </span>
        <span className="spacer" />
        {initial ? (
          <button type="button" className="small ghost" disabled={busy} onClick={() => void save('')}>
            Delete note
          </button>
        ) : null}
        <button type="button" className="small" onClick={onCancel} disabled={busy}>
          Cancel
        </button>
        <button className="small primary" disabled={busy || text === initial}>
          {busy ? 'Saving…' : 'Save note'}
        </button>
      </div>
    </form>
  );
}

function SyncBar({
  leetcode,
  onSynced,
  progress,
}: {
  leetcode: PlatformView | null;
  onSynced: (view: PlatformView) => Promise<Record<string, Progress> | null>;
  progress: Record<string, Progress>;
}) {
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState<{ ok: boolean; text: string } | null>(null);
  const { user } = useAuth();
  if (!leetcode) {
    return (
      <p className="q-sync-hint muted">
        <Link to={user ? `/u/${user.username}` : '/login'}>Link your LeetCode account</Link> on your profile and the
        problems you solve there are ticked here when it syncs.
      </p>
    );
  }
  const sync = async () => {
    setBusy(true);
    setNote(null);
    try {
      const view = await profiles.refresh('leetcode');
      const after = await onSynced(view);
      if (view.syncError) {
        setNote({ ok: false, text: view.syncError });
      } else {
        const ticked = Object.keys(after ?? {}).filter((s) => after?.[s].solved && !progress[s]?.solved).length;
        setNote({
          ok: true,
          text: ticked ? `Ticked ${ticked} problem${ticked === 1 ? '' : 's'}.` : 'Up to date: nothing new to tick.',
        });
      }
    } catch (e) {
      setNote({ ok: false, text: message(e) });
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className="q-sync">
      <button className="small" onClick={sync} disabled={busy}>
        {busy ? 'Syncing…' : 'Sync from LeetCode'}
      </button>
      <span className="muted">
        @{leetcode.handle}
        {leetcode.syncedAt ? `, last synced ${fmtDate(leetcode.syncedAt)}` : ''}. Each sync ticks the problems among your
        last 20 accepted LeetCode submissions; tick older ones by hand.
      </span>
      {note ? <span className={note.ok ? 'good' : 'bad'}>{note.text}</span> : null}
    </div>
  );
}
