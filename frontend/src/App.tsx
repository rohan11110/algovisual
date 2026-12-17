import { useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router';
import { ApiError, runAndWait } from './api';
import { CodeEditor, type Marks } from './components/CodeEditor';
import { Growth, useGrowth } from './components/Growth';
import { Controls, SPEEDS } from './components/Controls';
import { StatusBanner } from './components/StatusBanner';
import { SmartView } from './components/SmartView';
import { play } from './engine/java/adapter';
import { buildEngine } from './engine/models';
import { buildProgram, defaultInput, detect, harnessKey, InputError, signature, unsupported } from './leetcode/harness';
import { SAMPLES } from './samples';
import { useAuth } from './site/auth';
import { tracker } from './site/client';
import { dropDraft, loadDraft, saveDraft, type Draft } from './site/drafts';
import { ProblemBar } from './site/tracker/ProblemBar';
import type { ProblemDetail } from './site/types';
import { lineCounts, nextStop, stops, type Follow } from './trace/follow';
import { buildSteps, shortMethod } from './trace/replay';
import type { RunResult, RunStatus } from './trace/types';

type Mode = 'edit' | 'running' | 'view';

const DEFAULT_SAMPLE = SAMPLES.find((s) => s.name === 'BstInsert') ?? SAMPLES[0];
const MAX_SOURCE = 50 * 1024;
const MAX_NOTES = 8;

const END_NOTES: Partial<Record<RunStatus, string>> = {
  completed: 'Program finished.',
  runtime_error: 'Program stopped with an uncaught exception.',
  timeout: 'Program stopped: time limit reached.',
  limit_exceeded: 'Program stopped: limit reached.',
};

const times = (n: number) => (n === 1 ? 'once' : `${n} times`);

function fromSample(s: (typeof SAMPLES)[number]): Draft {
  const h = detect(s.code);
  return { code: s.code, inputs: { key: harnessKey(h), text: s.input ?? defaultInput(h) }, stdin: s.stdin, statement: '' };
}

function startOf(p: ProblemDetail, code: string): Draft {
  return { code, inputs: { key: harnessKey(detect(code)), text: p.exampleInput }, stdin: '', statement: '' };
}

export default function App() {
  const [sampleName, setSampleName] = useState(DEFAULT_SAMPLE?.name ?? '');
  const [code, setCode] = useState(DEFAULT_SAMPLE?.code ?? 'public class Main {\n  public static void main(String[] args) {\n  }\n}\n');
  const [stdin, setStdin] = useState(DEFAULT_SAMPLE?.stdin ?? '');
  const [mode, setMode] = useState<Mode>('edit');
  const [runStatus, setRunStatus] = useState<RunStatus | null>(null);
  const [result, setResult] = useState<RunResult | null>(null);
  const [submitted, setSubmitted] = useState<string | null>(null);
  const [apiError, setApiError] = useState<string | null>(null);
  // What ran: the code, plus the driver added for code without a main method.
  const [viewSource, setViewSource] = useState<string | null>(null);
  // Where the user's code ends in what ran; the engine ignores the driver after it.
  const [lastLine, setLastLine] = useState(Infinity);
  // What the problem asks, pasted by the user: one of the things the choice of picture is based on.
  const [statement, setStatement] = useState('');
  const [chosenView, setChosenView] = useState<string | null>(null);
  const [inputs, setInputs] = useState<{ key: string; text: string }>(() => {
    const h = detect(DEFAULT_SAMPLE?.code ?? '');
    return { key: harnessKey(h), text: DEFAULT_SAMPLE?.input ?? defaultInput(h) };
  });
  const [step, setStep] = useState(0);
  // The line or variable picked to jump along.
  const [follow, setFollow] = useState<Follow | null>(null);
  const [playing, setPlaying] = useState(false);
  const [speed, setSpeed] = useState(SPEEDS[1].ms);
  const abortRef = useRef<AbortController | null>(null);

  // /visualize?problem=<slug>: a problem from the question tracker, with the user's saved solution.
  const [params, setParams] = useSearchParams();
  const slug = params.get('problem');
  const { user } = useAuth();
  const authKnown = user !== undefined;
  const username = user?.username ?? null;
  const [problem, setProblem] = useState<ProblemDetail | null>(null);
  const [problemError, setProblemError] = useState<string | null>(null);
  const [savedCode, setSavedCode] = useState<string | null>(null);
  const [solved, setSolved] = useState(false);

  // Whose draft the editor's contents are: nothing is kept until that is known, or until something is typed.
  const [home, setHome] = useState<{ owner: string | null; slug: string | null } | null>(null);
  const [touched, setTouched] = useState(false);
  const [restored, setRestored] = useState(false);
  const [hasDraft, setHasDraft] = useState(false);
  // Choosing an example also leaves the problem; its contents must not be replaced by the draft.
  const keepContents = useRef(false);

  const fill = (d: Draft, sample: string) => {
    abortRef.current?.abort();
    setSampleName(sample);
    setCode(d.code);
    setInputs(d.inputs);
    setStdin(d.stdin);
    setStatement(d.statement);
    setResult(null);
    setApiError(null);
    setViewSource(null);
    setPlaying(false);
    setMode('edit');
    setTouched(false);
  };

  useEffect(() => {
    if (slug || !authKnown) return;
    setHome({ owner: username, slug: null });
    const d = loadDraft(username, null);
    setHasDraft(d !== null);
    setRestored(false);
    if (keepContents.current) {
      keepContents.current = false;
      return;
    }
    // Typed before the session check came back: what is on screen is newer than any draft.
    if (home === null && touched) return;
    if (d) fill(d, '');
    else if (home !== null && DEFAULT_SAMPLE) fill(fromSample(DEFAULT_SAMPLE), DEFAULT_SAMPLE.name);
    // Only a change of problem or account may replace what is in the editor.
  }, [slug, authKnown, username]);

  useEffect(() => {
    if (!slug) {
      setProblem(null);
      setProblemError(null);
      return;
    }
    if (!authKnown) return;
    let live = true;
    (async () => {
      try {
        const [p, mine] = await Promise.all([tracker.problem(slug), username ? tracker.progressOf(slug) : null]);
        if (!live) return;
        const start = mine?.code ?? p.template;
        const draft = loadDraft(username, slug);
        setProblem(p);
        setProblemError(null);
        setSavedCode(mine?.code ?? null);
        setSolved(!!mine?.solved);
        fill(draft ?? startOf(p, start), '');
        setHome({ owner: username, slug });
        setRestored(draft !== null && draft.code !== start);
      } catch (e) {
        if (live) setProblemError(e instanceof ApiError ? e.message : String(e));
      }
    })();
    return () => {
      live = false;
    };
  }, [slug, authKnown, username]);

  useEffect(() => {
    if (!home || !touched) return;
    const now: Draft = { code, inputs, stdin, statement };
    if (home.slug) {
      if (problem?.slug !== home.slug) return;
      const start = startOf(problem, savedCode ?? problem.template);
      if (code === start.code && inputs.text === start.inputs.text && !stdin && !statement) dropDraft(home.owner, home.slug);
      else saveDraft(home.owner, home.slug, now);
    } else {
      saveDraft(home.owner, null, now);
      setHasDraft(true);
    }
  }, [home, touched, problem, savedCode, code, inputs, stdin, statement]);

  const discardDraft = () => {
    if (!problem || !home) return;
    dropDraft(home.owner, home.slug);
    fill(startOf(problem, savedCode ?? problem.template), '');
    setRestored(false);
  };

  // Code without main (a LeetCode answer) is called with the input typed below the editor.
  const harness = useMemo(() => detect(code), [code]);
  const needsInput = harness.kind === 'method' || harness.kind === 'design';
  const inputKey = harnessKey(harness);
  const inputText = inputs.key === inputKey ? inputs.text : defaultInput(harness);
  const cannotBuild = useMemo(() => unsupported(harness), [harness]);

  useEffect(() => {
    document.title = problem ? `${problem.title} · Visualizer · AlgoTrack` : 'Visualizer · AlgoTrack';
  }, [problem]);

  const events = useMemo(() => result?.events ?? [], [result]);
  const steps = useMemo(() => buildSteps(events), [events]);
  const analysis = result?.analysis;
  const current = useMemo(() => play(events, steps, step, analysis, lastLine), [events, steps, step, analysis, lastLine]);
  const problemText = [problem?.title, problem?.topics.join(', '), statement].filter(Boolean).join('\n');
  const engine = useMemo(() => (result ? buildEngine(result, problemText, lastLine) : null), [result, problemText, lastLine]);

  useEffect(() => {
    if (!playing) return;
    if (step >= steps.length - 1) {
      setPlaying(false);
      return;
    }
    const t = setTimeout(() => setStep((s) => s + 1), speed);
    return () => clearTimeout(t);
  }, [playing, step, steps.length, speed]);

  const growth = useGrowth(submitted, harness, inputText);
  const hits = useMemo(() => lineCounts(steps, lastLine), [steps, lastLine]);
  const followed = useMemo(() => (follow ? stops(events, steps, follow) : []), [events, steps, follow]);
  const jump = (to: Follow, back = false) => {
    const next = nextStop(to === follow ? followed : stops(events, steps, to), step, back);
    if (next === null) return;
    setFollow(to);
    setPlaying(false);
    setStep(next);
  };

  const marks = useMemo<Marks>(() => {
    if (mode === 'view') {
      return { next: steps[step]?.line ?? null, prev: step > 0 ? steps[step - 1].line : null, errors: [], hits };
    }
    if (result?.status === 'compile_error' && submitted === code) {
      return { next: null, prev: null, errors: result.compileErrors.map((e) => e.line) };
    }
    return { next: null, prev: null, errors: [] };
  }, [mode, steps, step, result, submitted, code, hits]);

  const pickSample = (name: string) => {
    if (name === '') {
      const d = loadDraft(username, null);
      if (d) fill(d, '');
      return;
    }
    const s = SAMPLES.find((x) => x.name === name);
    if (!s) return;
    if (slug) {
      keepContents.current = true;
      setParams({}, { replace: true });
    }
    fill(fromSample(s), name);
  };

  const run = async () => {
    let source = code;
    let startLine = 0;
    let last = Infinity;
    if (needsInput) {
      try {
        ({ source, startLine, lastLine: last } = buildProgram(code, harness, inputText));
      } catch (e) {
        if (!(e instanceof InputError)) throw e;
        setResult(null);
        setApiError(`Input: ${e.message}`);
        return;
      }
    }
    if (new TextEncoder().encode(source).length > MAX_SOURCE) {
      setApiError('The program is larger than 50 KB.');
      return;
    }
    abortRef.current?.abort();
    const ac = new AbortController();
    abortRef.current = ac;
    setMode('running');
    setApiError(null);
    setResult(null);
    setRunStatus('queued');
    setSubmitted(code);
    setViewSource(source);
    setLastLine(last);
    setChosenView(null);
    setFollow(null);
    try {
      const view = await runAndWait(source, needsInput ? '' : stdin, setRunStatus, ac.signal);
      const r = view.result;
      if (!r) throw new ApiError(0, 'internal_error', 'The run finished without a result.');
      setResult(r);
      // Start on the driver's call into the user's code, after the inputs are built.
      setStep(startLine ? Math.max(0, buildSteps(r.events).findIndex((s) => s.line === startLine)) : 0);
      setPlaying(false);
      setMode(r.status === 'compile_error' || r.status === 'internal_error' || r.events.length === 0 ? 'edit' : 'view');
    } catch (e) {
      if (ac.signal.aborted) return;
      setApiError(e instanceof ApiError ? e.message : `Could not reach the backend: ${(e as Error).message}`);
      setMode('edit');
    } finally {
      if (abortRef.current === ac) abortRef.current = null;
      setRunStatus(null);
    }
  };

  const cancel = () => {
    abortRef.current?.abort();
    setMode('edit');
  };

  const edit = () => {
    setPlaying(false);
    setMode('edit');
  };

  const stepInfo = steps[step];
  const atEnd = steps.length > 0 && step === steps.length - 1 && stepInfo?.line === null;
  const groups = [...new Set(SAMPLES.map((s) => s.group))];

  return (
    <div className="app">
      <header className="topbar">
        <h1>Java Visualizer</h1>
        <label className="sample-pick">
          <span>Example</span>
          <select value={sampleName} onChange={(e) => pickSample(e.target.value)} disabled={mode === 'running'}>
            {sampleName === '' || hasDraft ? <option value="">Your code</option> : null}
            {groups.map((g) => (
              <optgroup key={g} label={g}>
                {SAMPLES.filter((s) => s.group === g).map((s) => (
                  <option key={s.name} value={s.name}>
                    {s.name}
                  </option>
                ))}
              </optgroup>
            ))}
          </select>
        </label>
        <div className="spacer" />
        {mode === 'view' ? (
          <button onClick={edit}>✎ Edit code</button>
        ) : mode === 'running' ? (
          <>
            <span className="running">{runStatus === 'running' ? 'Running…' : 'Waiting in queue…'}</span>
            <button onClick={cancel}>Cancel</button>
          </>
        ) : (
          <button className="primary" onClick={run} disabled={code.trim() === ''}>
            Visualize execution
          </button>
        )}
      </header>

      {problemError ? <div className="banner error problem-error">Could not open that problem: {problemError}</div> : null}
      {problem ? (
        <ProblemBar
          problem={problem}
          code={code}
          savedCode={savedCode}
          onSaved={setSavedCode}
          solved={solved}
          onSolved={setSolved}
          signedIn={!!user}
          restored={restored}
          onDiscard={discardDraft}
        />
      ) : null}

      <main className="layout">
        <section className="left">
          <div className="editor-wrap">
            <CodeEditor
              value={mode === 'view' && viewSource !== null ? viewSource : code}
              onChange={(v) => {
                setCode(v);
                setTouched(true);
                if (sampleName && v !== SAMPLES.find((s) => s.name === sampleName)?.code) setSampleName('');
              }}
              editable={mode === 'edit'}
              marks={marks}
              onLine={mode === 'view' ? (line) => hits.has(line) && jump({ kind: 'line', line }) : undefined}
            />
          </div>

          {mode === 'view' ? (
            <>
              <div className="legend">
                <span>
                  <span className="step-arrow prev">➜</span> line that just ran
                </span>
                <span>
                  <span className="step-arrow next">➜</span> next line to run
                </span>
              </div>
              <Controls
                step={step}
                count={steps.length}
                onStep={setStep}
                playing={playing}
                onPlaying={setPlaying}
                speed={speed}
                onSpeed={setSpeed}
              />
              {follow && followed.length > 0 ? (
                <div className="follow">
                  <span role="status">
                    {follow.kind === 'line' ? (
                      <>Line {follow.line}: {followed.includes(step) ? `run ${followed.indexOf(step) + 1} of ${followed.length}` : `runs ${times(followed.length)}`}</>
                    ) : (
                      <><code>{follow.name}</code>: {followed.includes(step) ? `change ${followed.indexOf(step) + 1} of ${followed.length}` : `changes ${times(followed.length)}`}</>
                    )}
                  </span>
                  <span className="spacer" />
                  <button className="small" onClick={() => jump(follow, true)}>◀ Previous</button>
                  <button className="small" onClick={() => jump(follow)}>Next ▶</button>
                  <button className="link" onClick={() => setFollow(null)} aria-label="Stop following">✕</button>
                </div>
              ) : (
                <div className="hint">Click a line, or a variable on the right, to jump to its next moment.</div>
              )}
              <div className="notes">
                {atEnd ? <div className="note end">{END_NOTES[result?.status ?? 'completed'] ?? 'Program finished.'}</div> : null}
                {!atEnd && stepInfo?.method ? <div className="note where">In {shortMethod(stepInfo.method)}</div> : null}
                {current.events.slice(0, MAX_NOTES).map((e) => (
                  <div key={e.id} className={`note op-${e.op}`}>
                    {e.explanation}
                  </div>
                ))}
                {current.events.length > MAX_NOTES ? <div className="note where">…and {current.events.length - MAX_NOTES} more</div> : null}
              </div>
            </>
          ) : needsInput ? (
            <div className="method-input">
              <div className="method-input-head">
                <span className="col-title">Input</span>
                <code>{signature(harness)}</code>
                <span className="spacer" />
                <button
                  className="link"
                  onClick={() => {
                    setInputs({ key: inputKey, text: problem?.exampleInput ?? defaultInput(harness) });
                    setTouched(true);
                  }}
                  disabled={mode !== 'edit'}
                >
                  Example input
                </button>
              </div>
              <textarea
                value={inputText}
                onChange={(e) => {
                  setInputs({ key: inputKey, text: e.target.value });
                  setTouched(true);
                }}
                rows={Math.min(8, Math.max(2, inputText.split('\n').length))}
                spellCheck={false}
                disabled={mode !== 'edit'}
              />
              <div className="hint">
                {harness.kind === 'design'
                  ? 'Two lines, as on LeetCode: the calls, then their arguments.'
                  : 'One value per line, as on LeetCode, or paste the example: nums = [2,7,11,15], target = 9.'}{' '}
                No main method needed: one is added that calls your code with this input.
              </div>
              {cannotBuild.length > 0 ? (
                <div className="hint warn">
                  {cannotBuild.join(', ')} can't be built from text. Add your own main method for this problem.
                </div>
              ) : null}
            </div>
          ) : (
            <details className="stdin" open={stdin !== ''}>
              <summary>Program input (stdin)</summary>
              <textarea
                value={stdin}
                onChange={(e) => {
                  setStdin(e.target.value);
                  setTouched(true);
                }}
                placeholder="Text the program reads from System.in"
                rows={3}
                disabled={mode !== 'edit'}
              />
            </details>
          )}

          {mode !== 'view' ? (
            <details className="stdin">
              <summary>Problem statement (optional){statement.trim() !== '' ? ' ✓' : ''}</summary>
              <textarea
                value={statement}
                onChange={(e) => {
                  setStatement(e.target.value);
                  setTouched(true);
                }}
                placeholder="Paste what the problem asks, for example from LeetCode"
                aria-label="Problem statement"
                rows={4}
                disabled={mode !== 'edit'}
              />
              <div className="hint">Helps choose the picture when the code alone leaves it open. It stays in your browser.</div>
            </details>
          ) : null}

          <div className="output">
            <div className="col-title">Output</div>
            <pre>{mode === 'view' ? current.state.output : (result?.stdout ?? '')}</pre>
            {result && result.stderr && (mode !== 'view' || atEnd) ? <pre className="stderr">{result.stderr}</pre> : null}
          </div>
        </section>

        <section className="right">
          {apiError ? <div className="banner error">{apiError}</div> : null}
          {result ? <StatusBanner result={result} /> : null}
          {mode === 'view' && engine ? (
            <SmartView
              engine={engine}
              played={current} at={steps[step]?.eventIndex ?? -1} chosen={chosenView} onChoose={setChosenView}
              onVariable={(name, frame) =>
                jump(follow?.kind === 'variable' && follow.name === name && follow.frame === frame ? follow : { kind: 'variable', name, frame })
              }
              growth={<Growth state={growth} harness={harness} />}
              followed={follow?.kind === 'variable' ? follow : null}
            />
          ) : (
            <div className="placeholder">
              {mode === 'running' ? (
                <p>Compiling and tracing your program…</p>
              ) : problem && code === problem.template ? (
                <>
                  <p>
                    This is LeetCode's empty starter code for <b>{problem.title}</b>. Write your solution on the left,
                    then press <b>Visualize execution</b> to step through it with the example input.
                  </p>
                  <p className="muted">
                    Read the problem on{' '}
                    <a href={problem.url} target="_blank" rel="noopener noreferrer">
                      LeetCode
                    </a>
                    . Save your code to the tracker to come back to it later.
                  </p>
                </>
              ) : (
                <>
                  <p>
                    Write a Java program on the left, paste a LeetCode solution (no main method needed), or pick an
                    example, then press <b>Visualize execution</b>.
                  </p>
                  <p className="muted">
                    The data structures it uses are recognized and drawn: arrays, grids, graphs, trees, recursion and more.
                    Step through line by line, or open the Memory tab to see the stack and every object.
                  </p>
                </>
              )}
            </div>
          )}
        </section>
      </main>
    </div>
  );
}
