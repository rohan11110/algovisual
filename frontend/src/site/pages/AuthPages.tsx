import { useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../api';
import { useAuth } from '../auth';
import { auth } from '../client';

/** Where to go after signing in: a path on this site from ?next=, else the profile. */
export function safeNext(next: string | null): string | null {
  return next && next.startsWith('/') && !next.startsWith('//') && !next.startsWith('/\\') ? next : null;
}

function useRedirectWhenSignedIn() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get('next'));
  useEffect(() => {
    if (user) navigate(next ?? `/u/${user.username}`, { replace: true });
  }, [user, navigate, next]);
}

export function LoginPage() {
  useRedirectWhenSignedIn();
  const { search } = useLocation();
  const { setUser } = useAuth();
  const [login, setLogin] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setUser(await auth.login(login, password));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="page narrow">
      <form className="card auth-form" onSubmit={submit}>
        <h1>Sign in</h1>
        <label>
          Email or username
          <input value={login} onChange={(e) => setLogin(e.target.value)} autoComplete="username" required autoFocus />
        </label>
        <label>
          Password
          <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
        </label>
        {error ? <div className="banner error small">{error}</div> : null}
        <button className="primary" disabled={busy}>
          {busy ? 'Signing in…' : 'Sign in'}
        </button>
        <p className="muted">
          New here? <Link to={`/signup${search}`}>Create an account</Link>
        </p>
      </form>
    </div>
  );
}

export function SignupPage() {
  useRedirectWhenSignedIn();
  const { search } = useLocation();
  const { setUser } = useAuth();
  const [form, setForm] = useState({ displayName: '', username: '', email: '', password: '' });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setUser(await auth.register(form));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="page narrow">
      <form className="card auth-form" onSubmit={submit}>
        <h1>Create your profile</h1>
        <label>
          Name
          <input value={form.displayName} onChange={set('displayName')} maxLength={60} autoComplete="name" autoFocus />
        </label>
        <label>
          Username
          <input
            value={form.username}
            onChange={(e) => setForm({ ...form, username: e.target.value.toLowerCase() })}
            pattern="[a-z0-9][a-z0-9_\-]{2,29}"
            title="3–30 characters: lower-case letters, digits, _ or -"
            autoComplete="username"
            required
          />
          <span className="hint">Your profile will be at /u/{form.username || 'username'}</span>
        </label>
        <label>
          Email
          <input type="email" value={form.email} onChange={set('email')} autoComplete="email" required />
        </label>
        <label>
          Password
          <input type="password" value={form.password} onChange={set('password')} minLength={8} maxLength={72} autoComplete="new-password" required />
          <span className="hint">At least 8 characters</span>
        </label>
        {error ? <div className="banner error small">{error}</div> : null}
        <button className="primary" disabled={busy}>
          {busy ? 'Creating…' : 'Create account'}
        </button>
        <p className="muted">
          Already have one? <Link to={`/login${search}`}>Sign in</Link>
        </p>
      </form>
    </div>
  );
}

export function NotFoundPage() {
  return (
    <div className="page narrow">
      <div className="card empty">
        <h2>Page not found</h2>
        <Link to="/">Back to home</Link>
      </div>
    </div>
  );
}
