// How values and objects are named in sentences and labels.

import { formatValue, shortClass, type HeapObject, type ProgramState } from '../trace/replay';
import { isRef, type Value } from '../trace/types';

const MAX_LABEL = 24;

const clip = (s: string, n = MAX_LABEL) => (s.length > n ? `${s.slice(0, n - 1)}…` : s);

/** Lambdas and their locals belong to the method that contains them. */
export function scopeOf(method: string): string {
  const m = /^(.*)\.lambda\$(.+)\$\d+$/.exec(method);
  return m ? `${m[1]}.${m[2] === 'static' ? '<clinit>' : m[2]}` : method;
}

/** An object's own value when it has one: the first field that is neither a reference nor a flag. */
export function ownValue(o: HeapObject): Value | undefined {
  for (const v of o.fields.values()) if (!isRef(v) && v !== null && typeof v !== 'boolean') return v;
  return undefined;
}

/** A short text for a value: small arrays and lists are written out, nodes show their value. */
export function label(state: ProgramState, v: Value, depth = 0): string {
  if (!isRef(v)) {
    if (typeof v === 'object' && v !== null && 'char' in v) return v.char;
    return clip(typeof v === 'string' ? v : formatValue(v));
  }
  const o = state.heap.get(v.ref);
  if (!o) return 'object';
  switch (o.kind) {
    case 'array':
    case 'list':
    case 'set':
    case 'deque':
    case 'queue':
    case 'collection':
      if (depth > 1) return '[…]';
      return clip(`[${o.values.slice(0, 8).map((x) => label(state, x, depth + 1)).join(', ')}${o.values.length > 8 ? ', …' : ''}]`);
    case 'map':
      return `{${o.entries.length} entries}`;
    case 'text':
      return clip(o.text);
    case 'object': {
      const own = ownValue(o);
      return own === undefined ? shortClass(o.className) : label(state, own, depth + 1);
    }
    default:
      return shortClass(o.className);
  }
}

/** A value inside a sentence. */
export function inline(state: ProgramState, v: Value): string {
  if (!isRef(v)) return clip(formatValue(v), 60);
  const o = state.heap.get(v.ref);
  if (o?.kind === 'object') {
    const own = ownValue(o);
    return own === undefined ? `a ${shortClass(o.className)}` : `${shortClass(o.className)} ${label(state, own)}`;
  }
  return label(state, v);
}

/** Whether a variable, a field or another object refers to an object yet. */
export const named = (state: ProgramState, id: string) => !nameOf(state, id).startsWith('a ');

/** The name the running code has for an object: a variable, a field, or a place inside another object. */
export function nameOf(state: ProgramState, id: string, depth = 0): string {
  const is = (v: Value) => isRef(v) && v.ref === id;
  for (let i = state.stack.length - 1; i >= 0; i--) {
    for (const [name, v] of state.stack[i].locals) if (name !== 'this' && !name.startsWith('$') && is(v)) return name;
  }
  for (const [key, v] of state.statics) if (is(v)) return key.slice(key.lastIndexOf('.') + 1);
  if (depth < 3) {
    for (const o of state.heap.values()) {
      for (const [field, v] of o.fields) if (is(v)) return o.kind === 'object' && depth === 0 ? field : `${nameOf(state, o.id, depth + 1)}.${field}`;
      const i = o.values.findIndex(is);
      if (i >= 0 && (o.kind === 'array' || o.kind === 'list')) return `${nameOf(state, o.id, depth + 1)}[${i}]`;
      const entry = o.entries.find(([, v]) => is(v));
      if (entry) return `${nameOf(state, o.id, depth + 1)}[${label(state, entry[0])}]`;
    }
  }
  const o = state.heap.get(id);
  return o ? `a ${shortClass(o.className)}` : 'an object';
}
