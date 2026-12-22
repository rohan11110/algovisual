import { useMemo, type ReactNode } from 'react';
import { CONFIDENT } from '../engine/classify';
import { label } from '../engine/naming';
import { project, type Engine } from '../engine/models';
import type { Played } from '../engine/java/adapter';
import type { View } from '../engine/types';
import { REGISTRY, renderModel } from '../renderers/registry';
import { shortMethod, visibleLocals, type ProgramState, type StepChanges } from '../trace/replay';
import { Visualizer } from './Visualizer';

interface Props {
  engine: Engine;
  played: Played;
  /** Index of the last event applied. */
  at: number;
  /** A view's id, 'memory', or null for the one the engine chose. */
  chosen: string | null;
  onChoose: (id: string) => void;
  /** A variable of the running call was picked. */
  onVariable: (name: string, frame: string) => void;
  followed: { name: string; frame: string } | null;
  /** The panel that measures how the work grows with the input. */
  growth: ReactNode;
}

const MEMORY = 'memory';
const GROWTH = 'growth';
const MAX_BESIDE = 3;

const sure = (c: number) => (c >= 0.85 ? 'High' : c >= 0.7 ? 'Good' : c >= CONFIDENT ? 'Fair' : 'Low');

/** The picture the engine chose for this program, the structures around it, and the memory view. */
export function SmartView({ engine, played, at, chosen, onChoose, onVariable, followed, growth }: Props) {
  const { views, primary } = engine.classification;
  const active = chosen === MEMORY || chosen === GROWTH || views.some((v) => v.id === chosen) ? chosen! : (primary ?? MEMORY);
  const view = views.find((v) => v.id === active);
  const beside = view ? views.filter((v) => v !== view && v.confidence >= CONFIDENT && v.kind !== 'recursion').slice(0, MAX_BESIDE) : [];

  return (
    <div className="smart">
      <div className="tabs" role="tablist" aria-label="Views of this program">
        {views.map((v) => (
          <Tab key={v.id} on={v.id === active} onClick={() => onChoose(v.id)} name={REGISTRY[v.kind].name} title={v.title} best={v.id === primary} />
        ))}
        <Tab on={active === MEMORY} onClick={() => onChoose(MEMORY)} name="Memory" title="stack and objects" best={primary === null} />
        <Tab on={active === GROWTH} onClick={() => onChoose(GROWTH)} name="Complexity" title="work by input size" best={false} />
      </div>

      {active === GROWTH ? (
        growth
      ) : view ? (
        <>
          <details className="why">
            <summary>
              {view.id === primary ? 'Chosen for this program' : 'Also found in this program'}: {REGISTRY[view.kind].name} ·{' '}
              {sure(view.confidence)} confidence ({Math.round(view.confidence * 100)}%)
            </summary>
            <ul>
              {view.reasons.map((r) => (
                <li key={r}>{r}</li>
              ))}
            </ul>
          </details>
          <div className="smart-body">
            <Stage engine={engine} view={view} played={played} at={at} main />
            {beside.length > 0 ? (
              <div className="beside">
                {beside.map((v) => (
                  <Stage key={v.id} engine={engine} view={v} played={played} at={at} />
                ))}
              </div>
            ) : null}
            <Variables state={played.scoped} changes={played.changes} onPick={onVariable} followed={followed} />
          </div>
        </>
      ) : (
        <>
          {primary === null ? (
            <div className="why plain">
              {views.length === 0
                ? 'No data structure stands out in this program, so this shows its memory.'
                : 'Not sure enough which picture fits this program, so this shows its memory. The tabs above are the best guesses.'}
            </div>
          ) : null}
          <Visualizer state={played.state} changes={played.changes} />
        </>
      )}
    </div>
  );
}

function Tab({ on, onClick, name, title, best }: { on: boolean; onClick: () => void; name: string; title: string; best: boolean }) {
  return (
    <button role="tab" aria-selected={on} className={on ? 'tab on' : 'tab'} onClick={onClick}>
      {best ? <span title="Chosen for this program">★ </span> : null}
      {name} <span className="tab-title">{title}</span>
    </button>
  );
}

function Stage({ engine, view, played, at, main }: { engine: Engine; view: View; played: Played; at: number; main?: boolean }) {
  const model = useMemo(() => project(engine, view, played, at), [engine, view, played, at]);
  const { name, legend } = REGISTRY[view.kind];
  const recursive = engine.classification.views.some((v) => v.kind === 'recursion');
  return (
    <section className={main ? 'stage main' : 'stage'} data-view={view.kind}>
      <div className="stage-head">
        <span className="col-title">{name}</span>
        <span className="stage-title">{view.title}</span>
        {main ? (
          <span className="marks-legend">
            {Object.entries(legend).filter(([m]) => (m !== 'path' || recursive) && (m !== 'window' || !!view.ranges?.length)).map(([m, text]) => (
              <span key={m}>
                <span className={`swatch ${m}`} /> {text}
              </span>
            ))}
          </span>
        ) : null}
      </div>
      {renderModel(model)}
    </section>
  );
}

/** Where the program is, and the plain variables of the method that is running. */
function Variables({
  state,
  changes,
  onPick,
  followed,
}: {
  state: ProgramState;
  changes: StepChanges;
  onPick: Props['onVariable'];
  followed: Props['followed'];
}) {
  const frame = state.stack[state.stack.length - 1];
  if (!frame) return null;
  const locals = visibleLocals(frame, state).filter(([name]) => name !== 'this');
  const path = state.stack.map((f) => shortMethod(f.method));
  return (
    <section className="stage variables">
      <div className="stage-head">
        <span className="col-title">Variables</span>
        <span className="stage-title">{path.length > 4 ? `${path[0]} › … › ${path.slice(-2).join(' › ')} (${path.length} calls deep)` : path.join(' › ')}</span>
      </div>
      <div className="vars">
        {locals.length === 0 ? <span className="stage-empty">none yet</span> : null}
        {locals.map(([name, v]) => (
          <button
            key={name}
            className={changes.locals.has(`${frame.id}:${name}`) ? 'var changed' : 'var'}
            title={`Go to the next change of ${name}`}
            aria-pressed={followed?.name === name && followed.frame === frame.id}
            onClick={() => onPick(name, frame.id)}
          >
            {name} = <b>{v === null ? 'null' : label(state, v)}</b>
          </button>
        ))}
      </div>
    </section>
  );
}
