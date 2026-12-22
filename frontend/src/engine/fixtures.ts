// Test helper: recorded runs (npm run fixtures) and shortcuts to play and draw them.
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { buildSteps } from '../trace/replay';
import type { RunResult } from '../trace/types';
import { play, type Played } from './java/adapter';
import { buildEngine, project } from './models';
import type { Model, ViewKind, VizEvent } from './types';

const dir = join(__dirname, '..', '__fixtures__');
const read = (path: string) => JSON.parse(readFileSync(join(dir, path), 'utf8'));

export interface Recorded {
  name: string;
  result: RunResult;
  lastLine: number;
}

export function load(name: string): Recorded {
  const data = read(`${name}.json`);
  return name.startsWith('cases/') ? { name, ...data } : { name, result: data, lastLine: Infinity };
}

export const ALL = [
  ...readdirSync(dir).filter((f) => f.endsWith('.json')),
  ...readdirSync(join(dir, 'cases')).map((f) => `cases/${f}`),
].map((f) => f.slice(0, -'.json'.length));

export function open(name: string, problem = '') {
  const { result, lastLine } = load(name);
  const steps = buildSteps(result.events);
  const engine = buildEngine(result, problem, lastLine);
  const views = engine.classification.views;
  const at = (i: number): Played => play(result.events, steps, i, result.analysis, lastLine);
  const draw = (kind: ViewKind, i: number): Model => project(engine, views.find((v) => v.kind === kind)!, at(i), steps[i].eventIndex);
  /** The first step whose events include a match, and its models. */
  const find = (test: (e: VizEvent, p: Played) => boolean): number => {
    for (let i = 0; i < steps.length; i++) {
      const p = at(i);
      if (p.events.some((e) => test(e, p))) return i;
    }
    throw new Error(`no step of ${name} matches`);
  };
  return { result, steps, engine, views, at, draw, find, primary: views.find((v) => v.id === engine.classification.primary) ?? null };
}
