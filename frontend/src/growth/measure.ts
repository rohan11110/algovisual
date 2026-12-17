// Runs a solution on larger and larger versions of its example and counts the steps of each.

import { runAndWait } from '../api';
import { blank, buildMeasurement, matchArgs, parseInput, show, type Harness } from '../leetcode/harness';
import type { RunResult } from '../trace/types';
import { choices, enlarge, type Choice, type Input } from './enlarge';
import { fit, inWords, type Growth, type Point } from './fit';

type MethodHarness = Extract<Harness, { kind: 'method' }>;

export interface Plan {
  source: string;
  callLines: number[];
  inputs: Input[];
}

export interface Measured {
  points: Point[];
  growth: Growth | null;
  words: string | null;
  /** Why larger sizes are missing, if the run did not finish them all. */
  stopped: string | null;
  grown: string[];
  /** "target = 9": inputs that stayed as they were. */
  kept: string[];
  /** Library calls in the code whose own work is not in the count. */
  hidden: string[];
}

const SIZES = [2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 14, 16, 20, 24, 28, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048];
/** Only a number grows: it costs nothing to write, so it can get much larger. */
const NUMBERS = [...SIZES, ...Array.from({ length: 9 }, (_, i) => 4096 * 2 ** i)];
const MAX_SOURCE = 50 * 1024;
const bytes = (s: string) => new TextEncoder().encode(s).length;

export function choicesFor(h: Harness, inputText: string): Choice[] {
  if (h.kind !== 'method') return [];
  try {
    return choices(h.method.params, matchArgs(h.method, parseInput(inputText)).values);
  } catch {
    return [];
  }
}

/** One program for all sizes: as many of them as fit in what the server accepts. */
export function plan(code: string, h: MethodHarness, inputText: string, choice: Choice): Plan {
  const { params } = h.method;
  const { values, pos } = matchArgs(h.method, parseInput(inputText));
  const onlyNumbers = params.every((p, i) => !choice.names.includes(p.name) || (typeof values[i] !== 'string' && !Array.isArray(values[i])));
  let inputs: Input[] = [];
  let room = MAX_SOURCE - bytes(code);
  for (const n of onlyNumbers ? NUMBERS : SIZES) {
    const input = enlarge(params, values, choice, n, pos);
    if (inputs.some((x) => x.n >= input.n)) continue;
    room -= input.values.reduce((s: number, v) => s + show(v).length, 0);
    if (room < 0) break;
    inputs.push(input);
  }
  for (;;) {
    const { source, callLines } = buildMeasurement(code, h, inputs);
    if (bytes(source) <= MAX_SOURCE || inputs.length <= 1) return { source, callLines, inputs };
    inputs = inputs.slice(0, -1);
  }
}

const HIDDEN =
  /\b(?:(Arrays|Collections)\s*\.\s*(sort|fill|copyOf|copyOfRange|equals|stream|reverse|binarySearch|max|min)|System\s*\.\s*(arraycopy))\b|\.\s*(sort|substring|indexOf|toCharArray|repeat|split|addAll|stream|replace|replaceAll|reverse)\s*\(/g;

/** Calls into the library that do more than a fixed amount of work. */
export function hiddenCalls(code: string): string[] {
  const out = new Set<string>();
  for (const m of blank(code).matchAll(HIDDEN)) out.add(m[2] ? `${m[1]}.${m[2]}` : (m[3] ?? m[4]));
  return [...out];
}

export function read(result: RunResult, p: Plan): Pick<Measured, 'points' | 'growth' | 'words' | 'stopped'> {
  const steps = new Map((result.counts ?? []).map((c) => [c.line, c.steps]));
  const points = p.inputs.flatMap((x, i) => (steps.has(p.callLines[i]) ? [{ n: x.n, steps: steps.get(p.callLines[i])! }] : []));
  const growth = fit(points);
  const next = p.inputs[points.length]?.n.toLocaleString('en');
  const at = next ? ` at n = ${next}` : '';
  const stopped =
    result.status === 'completed'
      ? null
      : result.status === 'limit_exceeded'
        ? `Stopped${at}: more than 20 million steps in total.`
        : result.status === 'timeout'
          ? `Stopped${at}: the time limit was reached.`
          : `Stopped${at}: the code ended with ${(result.error?.type ?? 'an error').split('.').pop()}${result.error?.message ? ` (${result.error.message})` : ''}.`;
  return { points, growth, words: inWords(points, growth), stopped };
}

export async function measure(code: string, h: MethodHarness, inputText: string, choice: Choice, signal: AbortSignal): Promise<Measured> {
  const p = plan(code, h, inputText, choice);
  const { result } = await runAndWait(p.source, '', () => {}, signal, 'count');
  if (!result) throw new Error('The run finished without a result.');
  if (result.status === 'compile_error') throw new Error(result.compileErrors[0]?.message ?? 'The code does not compile.');
  if (result.status === 'internal_error') throw new Error(result.error?.message ?? 'The measurement failed.');
  const { values } = matchArgs(h.method, parseInput(inputText));
  const last = p.inputs[p.inputs.length - 1];
  const kept = h.method.params.flatMap((param, i) => {
    if (choice.names.includes(param.name) || !last || show(last.values[i]) !== show(values[i])) return [];
    const text = show(values[i]);
    return [`${param.name} = ${text.length > 40 ? `${text.slice(0, 39)}…` : text}`];
  });
  return { ...read(result, p), grown: choice.names, kept, hidden: hiddenCalls(code) };
}
