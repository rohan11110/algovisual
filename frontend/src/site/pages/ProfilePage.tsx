import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError } from '../../api';
import { useAuth } from '../auth';
import { auth, profiles } from '../client';
import { combinedCalendar, compact, mergedTopics, streaks } from '../profile/aggregate';
import { SplitBar, TopicBars } from '../profile/Bars';
import { PLATFORM_COLOR } from '../profile/charts';
import { Heatmap } from '../profile/Heatmap';
import { LinkPlatform } from '../profile/LinkPlatform';
import { PlatformCard } from '../profile/PlatformCard';
import { PLATFORM_LABEL, type PlatformStats, type Profile } from '../types';

const STALE_MS = 6 * 3600 * 1000;

export function ProfilePage() {
  const { username = '' } = useParams();
  const { user, setUser } = useAuth();
  const [profile, setProfile] = useState<Profile | null>(null);
  const [error, setError] = useState<{ status: number; message: string } | null>(null);

  const load = useCallback(async () => {
    try {
      setProfile(await profiles.get(username));
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? { status: e.status, message: e.message } : { status: 0, message: String(e) });
    }
  }, [username]);

  useEffect(() => {
    setProfile(null);
    void load();
  }, [load]);

  // Stale stats are refreshed by the server in the background when the profile is viewed: look again shortly.
  useEffect(() => {
    if (!profile) return;
    const stale = profile.platforms.some((p) => !p.syncedAt || Date.now() - new Date(p.syncedAt).getTime() > STALE_MS);
    if (!stale) return;
    const t = setTimeout(() => void load(), 15_000);
    return () => clearTimeout(t);
  }, [profile, load]);

  const owner = !!user && !!profile && user.username === profile.username;
  const stats = useMemo(() => (profile?.platforms ?? []).map((p) => p.stats).filter((s): s is PlatformStats => !!s), [profile]);
  const today = useMemo(() => new Date(), []);
  const calendar = useMemo(() => combinedCalendar(stats), [stats]);
  const streak = useMemo(() => streaks(calendar, today), [calendar, today]);
  const topics = useMemo(() => mergedTopics(stats, 10), [stats]);

  useEffect(() => {
    document.title = profile ? `${profile.displayName} (@${profile.username}) · AlgoTrack` : 'AlgoTrack';
  }, [profile]);

  if (error) {
    return (
      <div className="page narrow">
        <div className="card empty">
          <h2>{error.status === 404 ? 'No such profile' : 'Could not load this profile'}</h2>
          <p className="muted">{error.message}</p>
          <Link to="/">Back to home</Link>
        </div>
      </div>
    );
  }
  if (!profile) return <div className="page loading">Loading profile…</div>;

  const totalSolved = stats.reduce((s, x) => s + x.solved, 0);
  const contests = stats.reduce((s, x) => s + (x.contest?.attended ?? 0), 0);
  const submissions = [...calendar.values()].reduce((a, b) => a + b, 0);
  const unlinked = profile.supportedPlatforms.filter((p) => !profile.platforms.some((v) => v.platform === p));

  return (
    <div className="page profile">
      <ProfileHeader profile={profile} owner={owner} onRenamed={(name) => {
        setProfile({ ...profile, displayName: name });
        if (user) setUser({ ...user, displayName: name });
      }} />

      {profile.platforms.length === 0 ? (
        <div className="card empty">
          <h2>{owner ? 'Add your coding profiles' : 'Nothing here yet'}</h2>
          <p className="muted">
            {owner
              ? 'Add your LeetCode and Codeforces usernames below. AlgoTrack fetches your public stats and keeps them up to date.'
              : `${profile.displayName} has not added any coding profiles yet.`}
          </p>
        </div>
      ) : (
        <>
          <section className="kpis" aria-label="Summary">
            <div className="kpi hero">
              <div className="kpi-label">Problems solved</div>
              <div className="kpi-value">{compact(totalSolved)}</div>
              <SplitBar
                parts={stats.map((s) => ({ label: PLATFORM_LABEL[s.platform], value: s.solved, color: PLATFORM_COLOR[s.platform] }))}
              />
            </div>
            <div className="kpi">
              <div className="kpi-label">Active days (last year)</div>
              <div className="kpi-value">{streak.activeDays}</div>
            </div>
            <div className="kpi">
              <div className="kpi-label">Longest streak</div>
              <div className="kpi-value">
                {streak.longest} <span className="kpi-unit">days</span>
              </div>
              <div className="kpi-sub">Current: {streak.current} days</div>
            </div>
            <div className="kpi">
              <div className="kpi-label">Contests</div>
              <div className="kpi-value">{contests}</div>
            </div>
          </section>

          <section className="card">
            <div className="card-title">
              <h3>Submissions in the last year</h3>
              <span className="muted">{submissions.toLocaleString('en')} across all platforms</span>
            </div>
            <Heatmap calendar={calendar} today={today} />
          </section>

          <div className="profile-grid">
            <div className="platform-list">
              {profile.platforms.map((p) => (
                <PlatformCard key={p.platform} view={p} owner={owner} onChange={load} />
              ))}
            </div>
            <aside>
              {topics.length > 0 ? (
                <section className="card">
                  <div className="card-title">
                    <h3>Top topics</h3>
                    <span className="muted">problems solved</span>
                  </div>
                  <TopicBars topics={topics} />
                </section>
              ) : null}
            </aside>
          </div>
        </>
      )}

      {owner && unlinked.length > 0 ? (
        <div className="link-grid">
          {unlinked.map((p) => (
            <LinkPlatform key={p} platform={p} onLinked={load} />
          ))}
        </div>
      ) : null}
    </div>
  );
}

function ProfileHeader({ profile, owner, onRenamed }: { profile: Profile; owner: boolean; onRenamed: (name: string) => void }) {
  const [editing, setEditing] = useState(false);
  const [name, setName] = useState(profile.displayName);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const initials = profile.displayName
    .split(/\s+/)
    .map((w) => w[0])
    .join('')
    .slice(0, 2)
    .toUpperCase();

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      const me = await auth.updateName(name);
      onRenamed(me.displayName);
      setEditing(false);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    }
  };

  const share = async () => {
    await navigator.clipboard?.writeText(window.location.href).catch(() => undefined);
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  };

  return (
    <section className="card profile-header">
      {/* Initials, not a platform photo: linked handles are not yet verified as the user's own. */}
      <div className="avatar initials" aria-hidden="true">
        {initials}
      </div>
      <div className="who">
        {editing ? (
          <form onSubmit={save} className="row">
            <input value={name} onChange={(e) => setName(e.target.value)} maxLength={60} autoFocus aria-label="Display name" />
            <button className="primary small">Save</button>
            <button type="button" className="small" onClick={() => setEditing(false)}>
              Cancel
            </button>
          </form>
        ) : (
          <h1>
            {profile.displayName}
            {owner ? (
              <button className="link small" onClick={() => setEditing(true)}>
                Edit
              </button>
            ) : null}
          </h1>
        )}
        {error ? <div className="banner error small">{error}</div> : null}
        <div className="muted">
          @{profile.username} · joined {new Date(profile.joinedAt).toLocaleDateString('en', { month: 'long', year: 'numeric' })}
        </div>
        <div className="chips">
          {profile.platforms.map((p) => (
            <a key={p.platform} className="chip" href={p.stats?.profileUrl} target="_blank" rel="noreferrer noopener">
              <span className="platform-dot" style={{ background: PLATFORM_COLOR[p.platform] }} aria-hidden="true" />
              {PLATFORM_LABEL[p.platform]}
            </a>
          ))}
        </div>
      </div>
      <div className="spacer" />
      <button onClick={share}>{copied ? 'Link copied' : 'Share profile'}</button>
    </section>
  );
}
