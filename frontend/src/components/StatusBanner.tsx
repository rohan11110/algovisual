import type { RunResult } from '../trace/types';
import { shortClass } from '../trace/replay';

const LIMITS: Record<string, string> = {
  steps: 'it ran more than 10,000 lines',
  depth: 'the call stack went deeper than 500 calls',
  traceSize: 'the trace grew past 5 MB',
  objects: 'it created too many objects to track',
  memory: 'it ran out of memory (128 MB)',
  output: 'it printed more than 64 KB',
};

/** Why the run ended, when that is anything other than a clean finish. */
export function StatusBanner({ result }: { result: RunResult }) {
  const items: { tone: 'error' | 'warn' | 'info'; text: string }[] = [];

  switch (result.status) {
    case 'compile_error':
      items.push({ tone: 'error', text: `Compilation failed with ${result.compileErrors.length} error${result.compileErrors.length === 1 ? '' : 's'}.` });
      break;
    case 'runtime_error': {
      const e = result.error;
      items.push({
        tone: 'error',
        text: e ? `Uncaught ${shortClass(e.type)}${e.message ? `: ${e.message}` : ''}` : `The program exited with code ${result.exitCode}.`,
      });
      break;
    }
    case 'timeout':
      items.push({ tone: 'warn', text: 'Stopped after 10 seconds. The trace shows everything up to that point.' });
      break;
    case 'limit_exceeded':
      items.push({
        tone: 'warn',
        text: `Stopped because ${LIMITS[result.limit ?? ''] ?? `a limit was reached (${result.limit})`}. The trace shows everything up to that point.`,
      });
      break;
    case 'internal_error':
      items.push({ tone: 'error', text: `The visualizer failed: ${result.error?.message ?? 'unknown error'}` });
      break;
    default:
      if (result.exitCode !== null && result.exitCode !== 0) {
        items.push({ tone: 'info', text: `The program exited with code ${result.exitCode}.` });
      }
  }
  if (result.truncated && result.status === 'completed') {
    items.push({ tone: 'warn', text: 'The trace is incomplete.' });
  }
  for (const w of result.warnings) items.push({ tone: 'info', text: w });

  if (items.length === 0) return null;
  return (
    <div className="banners">
      {items.map((it, i) => (
        <div key={i} className={`banner ${it.tone}`}>
          {it.text}
        </div>
      ))}
      {result.status === 'compile_error' ? (
        <ul className="compile-errors">
          {result.compileErrors.map((e, i) => (
            <li key={i}>
              <span className="loc">
                line {e.line}:{e.column}
              </span>{' '}
              {e.message}
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
