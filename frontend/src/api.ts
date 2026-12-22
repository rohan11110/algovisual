import type { RunStatus, RunView } from './trace/types';

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

const FINAL: RunStatus[] = ['completed', 'compile_error', 'runtime_error', 'timeout', 'limit_exceeded', 'internal_error'];

async function errorFrom(res: Response): Promise<ApiError> {
  try {
    const body = (await res.json()) as { error?: string; message?: string };
    return new ApiError(res.status, body.error ?? 'error', body.message ?? res.statusText);
  } catch {
    if (res.status === 502 || res.status === 503 || res.status === 504 || res.status === 500) {
      return new ApiError(res.status, 'unreachable', 'The backend is not running. Start it with backend-java/scripts/run-api.sh');
    }
    if (res.status === 400) {
      return new ApiError(400, 'bad_request', 'The server rejected the request before reading it, usually because the request headers (cookies) are too large. Clear cookies for 127.0.0.1 and try again.');
    }
    return new ApiError(res.status, 'error', res.statusText);
  }
}

export async function submitRun(code: string, stdin: string, signal?: AbortSignal, mode: 'trace' | 'count' = 'trace'): Promise<string> {
  const res = await fetch('/api/v1/runs', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code, stdin, mode }),
    signal,
  });
  if (res.status !== 202) throw await errorFrom(res);
  return ((await res.json()) as { id: string }).id;
}

export async function fetchRun(id: string, signal?: AbortSignal): Promise<RunView> {
  const res = await fetch(`/api/v1/runs/${encodeURIComponent(id)}`, { signal });
  if (!res.ok) throw await errorFrom(res);
  return (await res.json()) as RunView;
}

/** Submits code and polls until the run reaches a final status. */
export async function runAndWait(
  code: string,
  stdin: string,
  onStatus: (s: RunStatus) => void,
  signal?: AbortSignal,
  mode: 'trace' | 'count' = 'trace',
): Promise<RunView> {
  const id = await submitRun(code, stdin, signal, mode);
  onStatus('queued');
  let delay = 250;
  for (let attempt = 0; attempt < 240; attempt++) {
    await new Promise((r) => setTimeout(r, delay));
    const run = await fetchRun(id, signal);
    onStatus(run.status);
    if (FINAL.includes(run.status)) return run;
    delay = Math.min(1000, delay * 1.3);
  }
  throw new ApiError(0, 'timeout', 'The run did not finish; try again.');
}
