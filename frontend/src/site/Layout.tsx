import { Link, NavLink, Outlet, useNavigate } from 'react-router';
import { useAuth } from './auth';
import './site.css';

export function Logo() {
  return (
    <svg width="22" height="22" viewBox="0 0 24 24" aria-hidden="true">
      <rect x="2" y="13" width="5" height="9" rx="1.5" fill="var(--series-1)" />
      <rect x="9.5" y="8" width="5" height="14" rx="1.5" fill="var(--series-2)" />
      <rect x="17" y="2" width="5" height="20" rx="1.5" fill="var(--text)" />
    </svg>
  );
}

/** The frame every page shares: navigation on top, the page below. */
export function Layout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  return (
    <div className="site">
      <nav className="site-nav" aria-label="Main">
        <Link to="/" className="brand">
          <Logo /> AlgoTrack
        </Link>
        {user ? <NavLink to={`/u/${user.username}`}>Profile</NavLink> : null}
        <NavLink to="/questions">Questions</NavLink>
        <NavLink to="/visualize">Visualizer</NavLink>
        <span className="nav-soon" title="Coming soon">
          Contests <small>soon</small>
        </span>
        <span className="spacer" />
        {user === undefined ? null : user ? (
          <>
            <span className="muted user-name">{user.displayName}</span>
            <button
              className="small"
              onClick={async () => {
                await logout();
                navigate('/');
              }}
            >
              Sign out
            </button>
          </>
        ) : (
          <>
            <NavLink to="/login">Sign in</NavLink>
            <Link to="/signup" className="button primary small">
              Sign up
            </Link>
          </>
        )}
      </nav>
      <main className="site-main">
        <Outlet />
      </main>
    </div>
  );
}
