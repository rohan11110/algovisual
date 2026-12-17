// The editor's unsaved contents, kept in this browser so that signing in, following a link or
// reloading the page does not lose code. One draft per problem, and one for the visualizer on its
// own (slug null). A draft belongs to the account it was written under; one written while signed
// out moves to whoever signs in next, so it is not left behind for other people using the browser.

export interface Draft {
  code: string;
  /** The test input below the editor, with the signature it was written for. */
  inputs: { key: string; text: string };
  stdin: string;
  statement: string;
}

interface Stored extends Draft {
  at: number;
}

type Store = Pick<Storage, 'getItem' | 'setItem' | 'removeItem' | 'key' | 'length'>;

const PREFIX = 'algotrack.draft/';

// Usernames and slugs cannot contain a slash.
const keyOf = (owner: string | null, slug: string | null) => `${PREFIX}${owner ?? ''}/${slug ?? ''}`;

/** Null when the browser has no storage or refuses it, as some do in private windows. */
function browserStore(): Store | null {
  try {
    return globalThis.localStorage ?? null;
  } catch {
    return null;
  }
}

function read(store: Store, key: string): Stored | null {
  try {
    const d = JSON.parse(store.getItem(key) ?? 'null') as Partial<Stored> | null;
    if (!d || typeof d.code !== 'string') return null;
    const { key: forKey, text } = d.inputs ?? {};
    return {
      code: d.code,
      inputs: { key: typeof forKey === 'string' ? forKey : '', text: typeof text === 'string' ? text : '' },
      stdin: typeof d.stdin === 'string' ? d.stdin : '',
      statement: typeof d.statement === 'string' ? d.statement : '',
      at: typeof d.at === 'number' ? d.at : 0,
    };
  } catch {
    return null;
  }
}

/** Writes, dropping the oldest other drafts if the browser's storage is full. */
function write(store: Store, key: string, value: Stored): void {
  const text = JSON.stringify(value);
  for (;;) {
    try {
      store.setItem(key, text);
      return;
    } catch {
      const others = drafts(store).filter((k) => k !== key);
      if (others.length === 0) return;
      const age = (k: string) => read(store, k)?.at ?? 0;
      store.removeItem(others.reduce((a, b) => (age(b) < age(a) ? b : a)));
    }
  }
}

function drafts(store: Store): string[] {
  const out: string[] = [];
  for (let i = 0; i < store.length; i++) {
    const k = store.key(i);
    if (k?.startsWith(PREFIX)) out.push(k);
  }
  return out;
}

/** This person's draft. One written while signed out is taken over if it is the newer of the two. */
export function loadDraft(owner: string | null, slug: string | null, store: Store | null = browserStore()): Draft | null {
  if (!store) return null;
  const own = read(store, keyOf(owner, slug));
  if (owner === null) return own;
  const before = read(store, keyOf(null, slug));
  if (!before) return own;
  store.removeItem(keyOf(null, slug));
  if (own && own.at >= before.at) return own;
  write(store, keyOf(owner, slug), before);
  return before;
}

export function saveDraft(
  owner: string | null,
  slug: string | null,
  draft: Draft,
  store: Store | null = browserStore(),
  now = Date.now(),
): void {
  if (store) write(store, keyOf(owner, slug), { ...draft, at: now });
}

export function dropDraft(owner: string | null, slug: string | null, store: Store | null = browserStore()): void {
  store?.removeItem(keyOf(owner, slug));
}
