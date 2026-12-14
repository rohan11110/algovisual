import type { ProgramState } from '../trace/replay';
import { formatValue, shortClass } from '../trace/replay';
import { isRef, type Value } from '../trace/types';

interface Props {
  value: Value;
  state: ProgramState;
  /** Objects that are drawn in the heap; a reference to one becomes an arrow. */
  drawn: Set<string>;
  changed?: boolean;
}

/** One value in a frame, field, array cell or map entry. References become arrow sources. */
export function ValueView({ value, state, drawn, changed }: Props) {
  if (isRef(value)) {
    if (drawn.has(value.ref)) {
      return <span className={`ref-dot${changed ? ' changed' : ''}`} data-src={value.ref} data-changed={changed ? '1' : undefined} />;
    }
    const o = state.heap.get(value.ref);
    const label = o ? (o.kind === 'array' ? `${shortClass(o.className).replace(/\[\]$/, '')}[${o.length}]` : shortClass(o.className)) : 'object';
    return <span className={`val muted${changed ? ' changed' : ''}`}>{label}</span>;
  }
  const cls = value === null ? 'null' : typeof value === 'string' ? 'str' : typeof value === 'object' && 'char' in value ? 'chr' : 'prim';
  return <span className={`val ${cls}${changed ? ' changed' : ''}`}>{formatValue(value)}</span>;
}
