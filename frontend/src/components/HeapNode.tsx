import type { ReactNode } from 'react';
import type { HeapObject, ProgramState, StepChanges } from '../trace/replay';
import { shortClass } from '../trace/replay';
import { ValueView } from './ValueView';

interface Props {
  object: HeapObject;
  state: ProgramState;
  changes: StepChanges;
  drawn: Set<string>;
  /** Cells in a column, for the outer array of a 2D array or adjacency list. */
  vertical?: boolean;
}

const MAX_CELLS = 64;

function title(o: HeapObject): string {
  const name = shortClass(o.className);
  switch (o.kind) {
    case 'array':
      return `${name.replace(/\[\]$/, '')}[${o.length}]`;
    case 'list':
    case 'set':
    case 'deque':
    case 'queue':
    case 'collection':
    case 'map':
      return `${name} · size ${o.length}`;
    case 'lambda':
      return 'lambda';
    default:
      return name;
  }
}

/** One heap object, drawn according to its kind. */
export function HeapNode({ object: o, state, changes, drawn, vertical }: Props) {
  const isNew = changes.objects.has(o.id);
  const slotChanged = (slot: string) => changes.slots.has(`${o.id}:${slot}`);

  let body: ReactNode = null;
  switch (o.kind) {
    case 'array':
    case 'list':
    case 'set':
    case 'deque':
    case 'queue':
    case 'collection': {
      const shown = o.values.slice(0, MAX_CELLS);
      const more = o.values.length - shown.length + (o.truncated ? 1 : 0);
      body =
        shown.length === 0 ? (
          <div className="empty">empty</div>
        ) : (
          <div className={vertical ? 'cells vertical' : 'cells'}>
            {shown.map((v, i) => (
              <div className={`cell${slotChanged(String(i)) ? ' changed' : ''}`} key={i}>
                {o.kind === 'array' || o.kind === 'list' ? <div className="idx">{i}</div> : null}
                <div className="cv">
                  <ValueView value={v} state={state} drawn={drawn} changed={slotChanged(String(i))} />
                </div>
              </div>
            ))}
            {more > 0 ? <div className="cell more">…</div> : null}
          </div>
        );
      break;
    }
    case 'map': {
      const shown = o.entries.slice(0, MAX_CELLS);
      body =
        shown.length === 0 ? (
          <div className="empty">empty</div>
        ) : (
          <table className="entries">
            <tbody>
              {shown.map(([k, v], i) => (
                <tr key={i}>
                  <td>
                    <ValueView value={k} state={state} drawn={drawn} />
                  </td>
                  <td className="arrow-sep">↦</td>
                  <td>
                    <ValueView value={v} state={state} drawn={drawn} />
                  </td>
                </tr>
              ))}
              {o.entries.length > shown.length || o.truncated ? (
                <tr>
                  <td colSpan={3} className="more">…</td>
                </tr>
              ) : null}
            </tbody>
          </table>
        );
      break;
    }
    case 'object': {
      const fields = [...o.fields];
      body =
        fields.length === 0 ? null : (
          <table className="fields">
            <tbody>
              {fields.map(([name, v]) => (
                <tr key={name} className={slotChanged(name) ? 'changed' : undefined}>
                  <th>{name}</th>
                  <td>
                    <ValueView value={v} state={state} drawn={drawn} changed={slotChanged(name)} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        );
      break;
    }
    case 'text':
      body = <div className="text">{JSON.stringify(o.text)}</div>;
      break;
    default:
      body = null;
  }

  return (
    <div className={`node kind-${o.kind}${isNew ? ' fresh' : ''}`} data-node={o.id}>
      <div className="node-title">{title(o)}</div>
      {body}
    </div>
  );
}
