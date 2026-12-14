import { ApiError } from '../api';
import type {
  Me,
  Platform,
  PlatformView,
  ProblemDetail,
  Profile,
  Progress,
  ProgressUpdate,
  Sheet,
  SheetSummary,
} from './types';

/** Calls the AlgoTrack API. Changes carry the X-AlgoTrack header the server requires (CSRF guard). */
async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { 'X-AlgoTrack': '1' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let res: Response;
  try {
    res = await fetch(`/api/v1${path}`, {
      method,
      headers,
      credentials: 'same-origin',
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, 'unreachable', 'Could not reach the server. Is the backend running?');
  }
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  let json: { error?: string; message?: string } | null = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    // not JSON: a proxy or server error page
  }
  if (!res.ok) {
    if (json?.message) throw new ApiError(res.status, json.error ?? 'error', capitalize(json.message));
    if (res.status >= 500) throw new ApiError(res.status, 'unreachable', 'The backend is not running. Start it with backend-java/scripts/run-api.sh');
    throw new ApiError(res.status, 'error', res.statusText || `HTTP ${res.status}`);
  }
  return json as T;
}

const capitalize = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);

export const auth = {
  session: () => call<{ user: Me | null }>('GET', '/auth/session'),
  register: (r: { email: string; username: string; displayName: string; password: string }) =>
    call<Me>('POST', '/auth/register', r),
  login: (login: string, password: string) => call<Me>('POST', '/auth/login', { login, password }),
  logout: () => call<void>('POST', '/auth/logout'),
  updateName: (displayName: string) => call<Me>('PATCH', '/me', { displayName }),
};

export const profiles = {
  get: (username: string) => call<Profile>('GET', `/profiles/${encodeURIComponent(username)}`),
  link: (platform: Platform, handle: string) => call<PlatformView>('PUT', `/me/platforms/${platform}`, { handle }),
  refresh: (platform: Platform) => call<PlatformView>('POST', `/me/platforms/${platform}/refresh`),
  unlink: (platform: Platform) => call<void>('DELETE', `/me/platforms/${platform}`),
};

export const tracker = {
  sheets: () => call<SheetSummary[]>('GET', '/sheets'),
  sheet: (id: string) => call<Sheet>('GET', `/sheets/${encodeURIComponent(id)}`),
  problem: (slug: string) => call<ProblemDetail>('GET', `/problems/${encodeURIComponent(slug)}`),
  /** slug → progress, for problems with any progress; without saved code. */
  progress: () => call<Record<string, Progress>>('GET', '/me/progress'),
  /** One problem's progress, saved code included. */
  progressOf: (slug: string) => call<Progress>('GET', `/me/progress/${encodeURIComponent(slug)}`),
  update: (slug: string, change: ProgressUpdate) =>
    call<Progress>('PUT', `/me/progress/${encodeURIComponent(slug)}`, change),
};
