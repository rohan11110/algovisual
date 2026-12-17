// Runs LeetCode-style code that has no main method. The code is left exactly as written (so its
// line numbers stay the same); a driver class is appended after it that builds the inputs, calls
// the method and prints the result. Inputs use LeetCode's own format: one value per line, or the
// example line from the problem ("nums = [2,7,11,15], target = 9").

export interface Param {
  type: string;
  name: string;
}

export interface Method {
  name: string;
  returnType: string;
  params: Param[];
  isPublic: boolean;
  isPrivate: boolean;
  isStatic: boolean;
}

export interface ClassInfo {
  name: string;
  methods: Method[];
  ctors: Param[][];
}

export type Harness =
  /** The code has its own main method: run it as it is. */
  | { kind: 'main' }
  /** Call one method of class Solution with the given arguments. */
  | { kind: 'method'; cls: string; method: Method; classes: ClassInfo[] }
  /** A design problem: construct the class, then call a sequence of its methods. */
  | { kind: 'design'; cls: string; classes: ClassInfo[] }
  | { kind: 'none'; reason: string };

export interface Program {
  source: string;
  /** The driver line that calls the user's code; the visualization starts there. */
  startLine: number;
  /** The last line of the user's own code; what comes after it was added here. */
  lastLine: number;
}

export class InputError extends Error {}

// ---------------------------------------------------------------------------------------------
// Reading the Java source

/** The code with comments and string/char literals replaced by spaces; newlines are kept. */
export function blank(code: string): string {
  const out = code.split('');
  let i = 0;
  const wipe = (from: number, to: number) => {
    for (let k = from; k < to && k < out.length; k++) if (out[k] !== '\n') out[k] = ' ';
  };
  while (i < code.length) {
    const c = code[i];
    const n = code[i + 1];
    if (c === '/' && n === '/') {
      const end = code.indexOf('\n', i);
      const stop = end < 0 ? code.length : end;
      wipe(i, stop);
      i = stop;
    } else if (c === '/' && n === '*') {
      const end = code.indexOf('*/', i + 2);
      const stop = end < 0 ? code.length : end + 2;
      wipe(i, stop);
      i = stop;
    } else if (c === '"' && code.startsWith('"""', i)) {
      const end = code.indexOf('"""', i + 3);
      const stop = end < 0 ? code.length : end + 3;
      wipe(i, stop);
      i = stop;
    } else if (c === '"' || c === "'") {
      let k = i + 1;
      while (k < code.length && code[k] !== c && code[k] !== '\n') k += code[k] === '\\' ? 2 : 1;
      wipe(i, k + 1);
      i = k + 1;
    } else {
      i++;
    }
  }
  return out.join('');
}

const MODIFIERS = new Set([
  'public', 'private', 'protected', 'static', 'final', 'abstract', 'synchronized', 'native', 'strictfp', 'default',
]);

/** Splits on commas that are not inside <...>, (...) or [...]. */
function splitTop(s: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let cur = '';
  for (const ch of s) {
    if (ch === '<' || ch === '(' || ch === '[') depth++;
    else if (ch === '>' || ch === ')' || ch === ']') depth--;
    if (ch === ',' && depth === 0) {
      parts.push(cur);
      cur = '';
    } else cur += ch;
  }
  if (cur.trim() !== '') parts.push(cur);
  return parts;
}

const normType = (t: string) => t.replace(/\s+/g, '').replace(/\.\.\.$/, '[]');

function parseParams(s: string): Param[] {
  return splitTop(s).map((p) => {
    const words = p.replace(/@\w+(\([^)]*\))?/g, ' ').replace(/\bfinal\b/g, ' ').trim();
    const m = /^(.*?)\s*\b(\w+)\s*((?:\[\s*\])*)$/s.exec(words);
    if (!m) return { type: normType(words), name: '' };
    return { type: normType(m[1]) + m[3].replace(/\s+/g, ''), name: m[2] };
  });
}

/** The class body with every nested {...} collapsed to "{}", so only member headers remain. */
function collapse(body: string): string {
  let out = '';
  let depth = 0;
  for (const ch of body) {
    if (ch === '{') {
      if (depth === 0) out += '{';
      depth++;
    } else if (ch === '}') {
      depth--;
      if (depth === 0) out += '}';
    } else if (depth === 0) out += ch;
  }
  return out;
}

function parseMembers(name: string, body: string): ClassInfo {
  const info: ClassInfo = { name, methods: [], ctors: [] };
  // Each member ends at ';' (fields, abstract methods) or at its collapsed body '{}'.
  for (const raw of collapse(body).split(/;|\{\}/)) {
    const header = raw.replace(/@\w+(\([^)]*\))?/g, ' ').trim();
    const m = /^([\s\S]*?)\b(\w+)\s*\(([^()]*)\)\s*(?:throws\s+[\w.,\s]+)?$/.exec(header);
    if (!m) continue;
    const words = m[1].trim();
    if (/\b(class|interface|enum|record|new)\b|=/.test(words)) continue;
    const mods = new Set<string>();
    let rest = words;
    for (;;) {
      const w = /^(\w+)\s+/.exec(rest + ' ');
      if (!w || !MODIFIERS.has(w[1])) break;
      mods.add(w[1]);
      rest = rest.slice(w[0].length).trimStart();
    }
    if (rest.startsWith('<')) continue; // generic methods: their types cannot be built from text
    const params = parseParams(m[3]);
    if (rest === '' && m[2] === name) {
      if (!mods.has('private')) info.ctors.push(params);
      continue;
    }
    if (rest === '' || /\b(return|if|for|while|switch|else|catch)\b/.test(rest)) continue;
    info.methods.push({
      name: m[2],
      returnType: normType(rest),
      params,
      isPublic: mods.has('public'),
      isPrivate: mods.has('private'),
      isStatic: mods.has('static'),
    });
  }
  return info;
}

/** Top-level classes and their members. */
export function parseClasses(code: string): ClassInfo[] {
  const src = blank(code);
  const classes: ClassInfo[] = [];
  const re = /\bclass\s+(\w+)[^{;]*\{/g;
  let depth = 0;
  let pos = 0;
  for (let m = re.exec(src); m; m = re.exec(src)) {
    for (; pos < m.index; pos++) {
      if (src[pos] === '{') depth++;
      else if (src[pos] === '}') depth--;
    }
    if (depth !== 0) continue;
    const open = m.index + m[0].length - 1;
    let d = 0;
    let end = open;
    for (; end < src.length; end++) {
      if (src[end] === '{') d++;
      else if (src[end] === '}' && --d === 0) break;
    }
    classes.push(parseMembers(m[1], src.slice(open + 1, end)));
  }
  return classes;
}

/** Every class, record, interface and enum name the code declares, nested ones included. */
function declaredTypes(src: string): Set<string> {
  return new Set([...src.matchAll(/\b(?:class|interface|enum|record)\s+(\w+)/g)].map((m) => m[1]));
}

export function hasMain(code: string): boolean {
  return /\bvoid\s+main\s*\(/.test(blank(code));
}

const NODE_TYPES = new Set(['TreeNode', 'ListNode']);

export function detect(code: string): Harness {
  if (hasMain(code)) return { kind: 'main' };
  const classes = parseClasses(code);
  if (classes.length === 0) return { kind: 'none', reason: 'No class found.' };
  const solution = classes.find((c) => c.name === 'Solution');
  if (solution) {
    if (solution.ctors.some((p) => p.length > 0)) return { kind: 'design', cls: 'Solution', classes };
    const callable = solution.methods.filter((m) => !m.isPrivate && m.name !== 'main');
    const method = callable.find((m) => m.isPublic) ?? callable[0];
    if (!method) return { kind: 'none', reason: 'class Solution has no method to call.' };
    return { kind: 'method', cls: 'Solution', method, classes };
  }
  // A design problem ("class LRUCache"): the class with the most public members.
  const score = (c: ClassInfo) => c.methods.filter((m) => m.isPublic && !m.isStatic).length + (c.ctors.length > 0 ? 1 : 0);
  const candidates = classes.filter((c) => !NODE_TYPES.has(c.name) && score(c) > 0);
  if (candidates.length === 0) {
    return { kind: 'none', reason: 'No main method, no class Solution and no class with public methods.' };
  }
  const best = candidates.reduce((a, b) => (score(b) > score(a) ? b : a));
  return { kind: 'design', cls: best.name, classes };
}

/** Identifies the shape of the input, so typed input survives edits that do not change it. */
export function harnessKey(h: Harness): string {
  if (h.kind === 'method') return `method:${h.method.name}(${h.method.params.map((p) => p.type).join(',')})`;
  if (h.kind === 'design') {
    const c = h.classes.find((x) => x.name === h.cls)!;
    return `design:${c.name}:${c.methods.map((m) => m.name).join(',')}`;
  }
  return h.kind;
}

export function signature(h: Harness): string {
  if (h.kind === 'method') {
    return `${h.cls}.${h.method.name}(${h.method.params.map((p) => `${p.type} ${p.name}`).join(', ')})`;
  }
  if (h.kind === 'design') return `class ${h.cls}`;
  return '';
}

// ---------------------------------------------------------------------------------------------
// Types the driver can build from text

type Kind =
  | { k: 'int' | 'long' | 'short' | 'byte' | 'double' | 'float' | 'boolean' | 'char' | 'String'; boxed: boolean }
  | { k: 'array'; of: Kind; type: string }
  | { k: 'list'; impl: string; of: Kind }
  | { k: 'TreeNode' | 'ListNode' };

const PRIMS: Record<string, Kind> = {
  int: { k: 'int', boxed: false }, Integer: { k: 'int', boxed: true },
  long: { k: 'long', boxed: false }, Long: { k: 'long', boxed: true },
  short: { k: 'short', boxed: false }, Short: { k: 'short', boxed: true },
  byte: { k: 'byte', boxed: false }, Byte: { k: 'byte', boxed: true },
  double: { k: 'double', boxed: false }, Double: { k: 'double', boxed: true },
  float: { k: 'float', boxed: false }, Float: { k: 'float', boxed: true },
  boolean: { k: 'boolean', boxed: false }, Boolean: { k: 'boolean', boxed: true },
  char: { k: 'char', boxed: false }, Character: { k: 'char', boxed: true },
  String: { k: 'String', boxed: true },
};

const LISTS: Record<string, string> = {
  List: 'ArrayList', ArrayList: 'ArrayList', Collection: 'ArrayList', Iterable: 'ArrayList',
  LinkedList: 'LinkedList', Set: 'HashSet', HashSet: 'HashSet',
};

/** How to build a value of this type from text, or null if it cannot be. */
export function kindOf(type: string): Kind | null {
  if (PRIMS[type]) return PRIMS[type];
  if (type === 'TreeNode' || type === 'ListNode') return { k: type };
  if (type.endsWith('[]')) {
    const of = kindOf(type.slice(0, -2));
    // Arrays of generic types cannot be created in Java.
    if (!of || type.includes('<')) return null;
    return { k: 'array', of, type };
  }
  const g = /^(\w+)<(.+)>$/.exec(type);
  if (g && LISTS[g[1]]) {
    const of = kindOf(g[2]);
    if (!of || (of.k !== 'list' && 'boxed' in of && !of.boxed)) return null;
    return { k: 'list', impl: LISTS[g[1]], of };
  }
  return null;
}

/** Parameter types the driver cannot build from text. */
export function unsupported(h: Harness): string[] {
  const types: string[] = [];
  if (h.kind === 'method') types.push(...h.method.params.map((p) => p.type));
  if (h.kind === 'design') {
    const c = h.classes.find((x) => x.name === h.cls)!;
    for (const ps of c.ctors) types.push(...ps.map((p) => p.type));
    for (const m of c.methods.filter((x) => x.isPublic && !x.isStatic)) types.push(...m.params.map((p) => p.type));
  }
  return [...new Set(types.filter((t) => !kindOf(t)))];
}

// ---------------------------------------------------------------------------------------------
// LeetCode-format input

/** A number keeps its text, so long values do not lose precision. */
export class Num {
  readonly raw: string;
  constructor(raw: string) {
    this.raw = raw;
  }
  get isInteger(): boolean {
    return /^-?\d+$/.test(this.raw);
  }
}

export type Value = null | boolean | string | Num | Value[];

class Reader {
  i = 0;
  readonly s: string;
  constructor(s: string) {
    this.s = s;
  }
  skip() {
    while (this.i < this.s.length && /[\s,]/.test(this.s[this.i])) this.i++;
  }
  done() {
    this.skip();
    return this.i >= this.s.length;
  }
  fail(msg: string): never {
    const near = this.s.slice(this.i, this.i + 20).split('\n')[0];
    throw new InputError(near ? `${msg} near "${near}"` : msg);
  }
  value(): Value {
    this.skip();
    const c = this.s[this.i];
    if (c === '[') {
      this.i++;
      const items: Value[] = [];
      for (;;) {
        this.skip();
        if (this.s[this.i] === ']') {
          this.i++;
          return items;
        }
        if (this.i >= this.s.length) this.fail('missing ]');
        items.push(this.value());
      }
    }
    if (c === '"' || c === "'") return this.str(c);
    const m = /^(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|true|false|null)/.exec(this.s.slice(this.i));
    if (!m) this.fail('expected a value such as 5, "text", true, null or [1,2,3]');
    this.i += m[0].length;
    if (m[0] === 'true' || m[0] === 'false') return m[0] === 'true';
    if (m[0] === 'null') return null;
    return new Num(m[0]);
  }
  str(q: string): string {
    let out = '';
    this.i++;
    while (this.i < this.s.length && this.s[this.i] !== q) {
      if (this.s[this.i] === '\\') {
        const e = this.s[this.i + 1];
        const map: Record<string, string> = { n: '\n', t: '\t', r: '\r', b: '\b', f: '\f', '0': '\0' };
        if (e === 'u') {
          out += String.fromCharCode(parseInt(this.s.slice(this.i + 2, this.i + 6), 16));
          this.i += 6;
          continue;
        }
        out += map[e] ?? e;
        this.i += 2;
      } else out += this.s[this.i++];
    }
    if (this.s[this.i] !== q) this.fail('unclosed string');
    this.i++;
    return out;
  }
  /** An optional "name =" before a value. */
  name(): string | null {
    this.skip();
    const m = /^([A-Za-z_]\w*)\s*=(?!=)/.exec(this.s.slice(this.i));
    if (!m) return null;
    this.i += m[0].length;
    return m[1];
  }
}

export interface Arg {
  name: string | null;
  value: Value;
}

/** Reads values in LeetCode format. "Input:" and anything from "Output:" on are ignored. */
export function parseInput(text: string): Arg[] {
  let s = text.replace(/^\s*Input\s*:/i, '');
  const out = /^\s*Output\s*:/im.exec(s);
  if (out) s = s.slice(0, out.index);
  const r = new Reader(s);
  const args: Arg[] = [];
  while (!r.done()) {
    const name = r.name();
    args.push({ name, value: r.value() });
  }
  return args;
}

// ---------------------------------------------------------------------------------------------
// Java expressions for values

export const show = (v: Value): string =>
  v === null ? 'null' : v instanceof Num ? v.raw : Array.isArray(v) ? `[${v.map(show).join(',')}]` : JSON.stringify(v);

const javaString = (s: string) => JSON.stringify(s);

function javaChar(s: string): string {
  const esc: Record<string, string> = { "'": "\\'", '\\': '\\\\', '\n': '\\n', '\t': '\\t', '\r': '\\r', '\0': '\\0' };
  return `'${esc[s] ?? s}'`;
}

interface Needs {
  tree: boolean;
  list: boolean;
  cycle: boolean;
  find: boolean;
}

function javaValue(kind: Kind, v: Value, where: string, needs: Needs): string {
  const bad = (what: string): never => {
    throw new InputError(`${where}: expected ${what}, got ${show(v)}`);
  };
  if (v === null) {
    if ('boxed' in kind && !kind.boxed) bad(`a ${kind.k}`);
    return 'null';
  }
  switch (kind.k) {
    case 'int':
    case 'short':
    case 'byte':
    case 'long': {
      if (!(v instanceof Num) || !v.isInteger) return bad('a whole number');
      if (kind.k === 'long') return `${v.raw}L`;
      if (kind.k === 'int') {
        const n = Number(v.raw);
        if (n > 2147483647 || n < -2147483648) bad('a number that fits in an int');
        return v.raw;
      }
      return `(${kind.k}) ${v.raw}`;
    }
    case 'double':
    case 'float': {
      if (!(v instanceof Num)) return bad('a number');
      const d = v.isInteger ? `${v.raw}.0` : v.raw;
      return kind.k === 'float' ? `${d}f` : d;
    }
    case 'boolean':
      if (typeof v !== 'boolean') bad('true or false');
      return String(v);
    case 'char':
      if (typeof v !== 'string' || [...v].length !== 1 || v.length !== 1) bad('one character, such as "a"');
      return javaChar(v as string);
    case 'String':
      if (typeof v !== 'string') bad('a string in double quotes, such as "abc"');
      return javaString(v as string);
    case 'array': {
      if (!Array.isArray(v)) return bad('an array such as [1,2,3]');
      return `new ${kind.type}{${v.map((x, i) => javaValue(kind.of, x, `${where}[${i}]`, needs)).join(', ')}}`;
    }
    case 'list': {
      if (!Array.isArray(v)) return bad('a list such as [1,2,3]');
      if (v.length === 0) return `new ${kind.impl}<>()`;
      return `new ${kind.impl}<>(Arrays.asList(${v.map((x, i) => javaValue(kind.of, x, `${where}[${i}]`, needs)).join(', ')}))`;
    }
    case 'TreeNode': {
      if (!Array.isArray(v)) return bad('a tree in level order, such as [3,9,20,null,null,15,7]');
      needs.tree = true;
      return `tree(new Integer[]{${v.map((x, i) => javaValue(PRIMS.Integer, x, `${where}[${i}]`, needs)).join(', ')}})`;
    }
    case 'ListNode': {
      if (!Array.isArray(v)) return bad('a list such as [1,2,3]');
      needs.list = true;
      return `list(new int[]{${v.map((x, i) => javaValue(PRIMS.int, x, `${where}[${i}]`, needs)).join(', ')}})`;
    }
  }
}

/** An expression that prints a value of this type readably, or null to leave it to the picture. */
function printable(type: string, expr: string, needs: Needs): string | null {
  if (type === 'void') return null;
  if (type === 'TreeNode') return null;
  if (type === 'ListNode') {
    needs.list = true;
    return `show(${expr})`;
  }
  if (/\[\]\[\]$/.test(type)) return `Arrays.deepToString(${expr})`;
  if (type.endsWith('[]')) return `Arrays.toString(${expr})`;
  return expr;
}

// ---------------------------------------------------------------------------------------------
// The driver

const TREE_NODE = `class TreeNode {
    int val;
    TreeNode left;
    TreeNode right;
    TreeNode() {}
    TreeNode(int val) { this.val = val; }
    TreeNode(int val, TreeNode left, TreeNode right) { this.val = val; this.left = left; this.right = right; }
}`;

const LIST_NODE = `class ListNode {
    int val;
    ListNode next;
    ListNode() {}
    ListNode(int val) { this.val = val; }
    ListNode(int val, ListNode next) { this.val = val; this.next = next; }
}`;

const TREE_HELPER = `    // Builds a tree from LeetCode's level-order list, where null means no child.
    static TreeNode tree(Integer[] values) {
        if (values.length == 0 || values[0] == null) return null;
        TreeNode root = new TreeNode(values[0]);
        Queue<TreeNode> queue = new ArrayDeque<>();
        queue.add(root);
        for (int i = 1; i < values.length; i += 2) {
            TreeNode node = queue.remove();
            if (values[i] != null) queue.add(node.left = new TreeNode(values[i]));
            if (i + 1 < values.length && values[i + 1] != null) queue.add(node.right = new TreeNode(values[i + 1]));
        }
        return root;
    }`;

const LIST_HELPER = `    static ListNode list(int[] values) {
        ListNode dummy = new ListNode(0), tail = dummy;
        for (int v : values) tail = tail.next = new ListNode(v);
        return dummy.next;
    }

    static String show(ListNode node) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; node != null && i < 50; i++, node = node.next) sb.append(i > 0 ? ", " : "").append(node.val);
        return sb.append(node != null ? ", ...]" : "]").toString();
    }`;

const CYCLE_HELPER = `    // pos is the index of the node the tail links back to (-1: no cycle), as on LeetCode.
    static ListNode list(int[] values, int pos) {
        ListNode head = list(values), tail = head, join = null;
        for (int i = 0; tail != null; i++, tail = tail.next) {
            if (i == pos) join = tail;
            if (tail.next == null) { tail.next = join; break; }
        }
        return head;
    }`;

const FIND_HELPER = `    // The node holding this value, as LeetCode means when it gives a tree node as a number.
    static TreeNode find(TreeNode node, int val) {
        if (node == null || node.val == val) return node;
        TreeNode left = find(node.left, val);
        return left != null ? left : find(node.right, val);
    }`;

// LeetCode imports these packages for you; the driver needs java.util itself.
const FUNCTION_TYPES = /\b(Function|BiFunction|Supplier|Consumer|BiConsumer|Predicate|BiPredicate|UnaryOperator|BinaryOperator|Int\w*(Function|Operator|Predicate|Consumer|Supplier)|ToIntFunction|ToLongFunction|ToDoubleFunction)\b/;
const STREAM_TYPES = /\b(Collectors|Stream|IntStream|LongStream|DoubleStream)\b/;

/** Adds LeetCode's implicit imports on the first line, so no line number changes. */
function withImports(code: string): string {
  const src = blank(code);
  let imports = 'import java.util.*;';
  if (FUNCTION_TYPES.test(src)) imports += ' import java.util.function.*;';
  if (STREAM_TYPES.test(src)) imports += ' import java.util.stream.*;';
  const pkg = /^\s*package\s+[\w.]+\s*;/.exec(src);
  if (pkg) return code.slice(0, pkg[0].length) + ' ' + imports + code.slice(pkg[0].length);
  return imports + ' ' + code;
}

function driverName(declared: Set<string>): string {
  return ['Main', 'Driver', 'LeetCodeMain'].find((n) => !declared.has(n)) ?? 'DsaVizMain';
}

function fresh(base: string, taken: Set<string>): string {
  let n = base;
  for (let i = 2; taken.has(n); i++) n = `${base}${i}`;
  taken.add(n);
  return n;
}

const looksLikeDesign = (args: Arg[]) =>
  args.length === 2 &&
  Array.isArray(args[0].value) &&
  args[0].value.length > 0 &&
  args[0].value.every((x) => typeof x === 'string') &&
  Array.isArray(args[1].value);

/** The value given for each parameter, by name where every value is named, otherwise in order; and LeetCode's "pos". */
export function matchArgs(method: Method, given: Arg[]): { values: Value[]; pos?: Value } {
  const args = [...given];
  const params = method.params;
  const names = new Set(params.map((p) => p.name));
  // LeetCode's linked-list cycle problems give "pos" next to the list; it is not a parameter.
  // In LeetCode's own test cases it is an unnamed value right after the list.
  let pos: Value | undefined;
  const listAt = params.findIndex((p) => p.type === 'ListNode');
  const posAt = args.findIndex((a) => a.name === 'pos' && !names.has('pos'));
  if (posAt >= 0 && listAt >= 0) pos = args.splice(posAt, 1)[0].value;
  else if (listAt >= 0 && args.length === params.length + 1 && args.every((a) => a.name === null)) {
    const extra = args[listAt + 1]?.value;
    if (extra instanceof Num && extra.isInteger) pos = args.splice(listAt + 1, 1)[0].value;
  }

  const sig = `${method.name}(${params.map((p) => `${p.type} ${p.name}`).join(', ')})`;
  if (args.length !== params.length) {
    throw new InputError(
      `${sig} takes ${params.length} input${params.length === 1 ? '' : 's'}, but ${args.length} ${args.length === 1 ? 'was' : 'were'} given.`,
    );
  }
  const byName = args.every((a) => a.name !== null && names.has(a.name)) && new Set(args.map((a) => a.name)).size === args.length;
  return { values: params.map((p, i) => (byName ? args.find((a) => a.name === p.name)!.value : args[i].value)), pos };
}

/** The driver's statements. `hoist` may move the building of an input elsewhere; it returns what to write instead. */
function methodBody(
  h: Extract<Harness, { kind: 'method' }>,
  { values, pos }: ReturnType<typeof matchArgs>,
  needs: Needs,
  hoist = (_: Param, expr: string) => expr,
): string[] {
  const { method } = h;
  const params = method.params;
  const taken = new Set(params.map((p) => p.name).concat(['args', 'tree', 'list', 'show', 'find']));
  const lines: string[] = [];
  // A tree node given as a plain value (LeetCode's lowest-common-ancestor problems) is the node
  // with that value in the tree built from an earlier parameter.
  const treeParam = params.find((p, i) => p.type === 'TreeNode' && Array.isArray(values[i]));
  params.forEach((p, i) => {
    const kind = kindOf(p.type);
    if (!kind) throw new InputError(`${p.type} ${p.name} cannot be built from input text; write a main method for this one.`);
    const v = values[i];
    if (kind.k === 'TreeNode' && v instanceof Num && v.isInteger && treeParam && params.indexOf(treeParam) < i) {
      needs.find = true;
      lines.push(`TreeNode ${p.name} = find(${treeParam.name}, ${v.raw});`);
      return;
    }
    let expr = javaValue(kind, v, p.name, needs);
    if (kind.k === 'ListNode' && pos !== undefined) {
      if (!(pos instanceof Num) || !pos.isInteger) throw new InputError(`pos: expected a whole number, got ${show(pos)}`);
      needs.cycle = true;
      expr = expr.replace(/\)$/, `, ${pos.raw})`);
    }
    lines.push(`${p.type} ${p.name} = ${hoist(p, expr)};`);
  });

  const argList = params.map((p) => p.name).join(', ');
  let call: string;
  if (method.isStatic) call = `${h.cls}.${method.name}(${argList})`;
  else {
    const obj = fresh('solution', taken);
    lines.push(`${h.cls} ${obj} = new ${h.cls}();`);
    call = `${obj}.${method.name}(${argList})`;
  }
  const callIndex = lines.length;
  if (method.returnType === 'void') {
    lines.push(`${call};`);
    // In-place problems (reverse an array, rotate a matrix): print what changed.
    for (const p of params) {
      const k = kindOf(p.type);
      if (k && (k.k === 'array' || k.k === 'list' || k.k === 'ListNode')) {
        lines.push(`System.out.println(${javaString(`${p.name} = `)} + ${printable(p.type, p.name, needs)});`);
      }
    }
  } else {
    const result = fresh('result', taken);
    lines.push(`${method.returnType} ${result} = ${call};`);
    const out = printable(method.returnType, result, needs);
    if (out) lines.push(`System.out.println(${out});`);
  }
  return [...lines.slice(0, callIndex), '\u0000', ...lines.slice(callIndex)];
}

function designBody(h: Extract<Harness, { kind: 'design' }>, args: Arg[], needs: Needs): string[] {
  if (!looksLikeDesign(args)) {
    throw new InputError(
      `${h.cls} is a design problem: give two lines as on LeetCode, the calls and their arguments, e.g.\n` +
        `["${h.cls}", "method"]\n[[], []]`,
    );
  }
  const ops = args[0].value as string[];
  const opArgs = args[1].value as Value[];
  if (ops.length !== opArgs.length) {
    throw new InputError(`There are ${ops.length} calls but ${opArgs.length} argument lists.`);
  }
  const cls = h.classes.find((c) => c.name === ops[0]) ?? h.classes.find((c) => c.name === h.cls)!;
  if (ops[0] !== cls.name) throw new InputError(`The first call should be the constructor "${cls.name}", not "${ops[0]}".`);

  const argsFor = (params: Param[], v: Value, what: string) => {
    if (!Array.isArray(v)) throw new InputError(`${what}: expected an argument list such as [1, 2], got ${show(v)}`);
    return params.map((p, i) => {
      const kind = kindOf(p.type);
      if (!kind) throw new InputError(`${what}: ${p.type} cannot be built from input text; write a main method for this one.`);
      return javaValue(kind, v[i], `${what} ${p.name}`, needs);
    });
  };

  const lines: string[] = ['\u0000'];
  const ctorArgs = opArgs[0];
  const n = Array.isArray(ctorArgs) ? ctorArgs.length : -1;
  const ctor = cls.ctors.find((p) => p.length === n) ?? (n === 0 && cls.ctors.length === 0 ? [] : undefined);
  if (!ctor) throw new InputError(`${cls.name} has no constructor taking ${n} argument${n === 1 ? '' : 's'}.`);
  lines.push(`${cls.name} obj = new ${cls.name}(${argsFor(ctor, ctorArgs, cls.name).join(', ')});`);

  for (let i = 1; i < ops.length; i++) {
    const v = opArgs[i];
    const count = Array.isArray(v) ? v.length : -1;
    const m = cls.methods.find((x) => x.name === ops[i] && x.params.length === count && !x.isPrivate);
    if (!m) throw new InputError(`${cls.name} has no method ${ops[i]} taking ${count} argument${count === 1 ? '' : 's'}.`);
    const call = `obj.${m.name}(${argsFor(m.params, v, `${ops[i]} (call ${i})`).join(', ')})`;
    const out = printable(m.returnType, call, needs);
    if (out) lines.push(`System.out.println(${javaString(`${m.name}${show(v).replace(/^\[(.*)\]$/, '($1)')} = `)} + ${out});`);
    else lines.push(`${call};`);
  }
  return lines;
}

/** The program to run: the code as written, plus a driver that calls it with these inputs. */
export function buildProgram(code: string, h: Harness, inputText: string): Program {
  if (h.kind === 'main') return { source: code, startLine: 0, lastLine: Infinity };
  if (h.kind === 'none') throw new InputError(h.reason);
  const args = parseInput(inputText);
  const needs: Needs = { tree: false, list: false, cycle: false, find: false };
  const designInput = h.kind === 'method' && looksLikeDesign(args) && h.classes.some((c) => c.name === (args[0].value as string[])[0]);
  const body =
    h.kind === 'design' || designInput
      ? designBody({ kind: 'design', cls: h.kind === 'design' ? h.cls : ((args[0].value as string[])[0]), classes: h.classes }, args, needs)
      : methodBody(h as Extract<Harness, { kind: 'method' }>, matchArgs(h.method, args), needs);

  const { source, marks, lastLine } = assemble(code, body, needs);
  return { source, startLine: marks[0] ?? 0, lastLine };
}

export interface Measurement {
  source: string;
  /** The line of main that calls the code, for each input in order. */
  callLines: number[];
}

/** A program that calls the method once per input, smallest first, each time on a new object and its own line. */
export function buildMeasurement(code: string, h: Extract<Harness, { kind: 'method' }>, inputs: ReturnType<typeof matchArgs>[]): Measurement {
  const needs: Needs = { tree: false, list: false, cycle: false, find: false };
  // Inputs are built in methods of their own: main may not grow past Java's limit of 64 KB per method.
  const builders: string[] = [];
  const body = inputs.flatMap((input) => {
    const lines = methodBody(h, input, needs, (p, expr) => {
      if (expr.length < 100) return expr;
      builders.push(`    static ${p.type} input${builders.length + 1}() { return ${expr}; }`);
      return `input${builders.length}()`;
    });
    const call = lines.indexOf('\u0000');
    return ['{', ...lines.slice(0, call + 2), '}'];
  });
  const { source, marks } = assemble(code, body, needs, builders);
  return { source, callLines: marks };
}

/** The code as written, then a main method with these statements; '\u0000' marks the line after it. */
function assemble(code: string, body: string[], needs: Needs, members: string[] = []): { source: string; marks: number[]; lastLine: number } {
  const src = blank(code);
  const declared = declaredTypes(src);
  const name = driverName(declared);
  const helpers: string[] = [...members];
  if (needs.tree) helpers.push(TREE_HELPER);
  if (needs.list) helpers.push(LIST_HELPER);
  if (needs.cycle) helpers.push(CYCLE_HELPER);
  if (needs.find) helpers.push(FIND_HELPER);

  const uses = (t: string) => new RegExp(`\\b${t}\\b`).test(src) || needs[t === 'TreeNode' ? 'tree' : 'list'];
  const defs: string[] = [];
  if (uses('TreeNode') && !declared.has('TreeNode')) defs.push(TREE_NODE);
  if (uses('ListNode') && !declared.has('ListNode')) defs.push(LIST_NODE);

  const head = withImports(code).replace(/\s*$/, '');
  const lines = [head, '', `// ---- Added by the visualizer to run the code above with your input ----`];
  for (const d of defs) lines.push(d, '');
  lines.push(`class ${name} {`, '    public static void main(String[] args) {');
  const marks: number[] = [];
  let count = lines.join('\n').split('\n').length;
  for (const l of body) {
    if (l === '\u0000') {
      marks.push(count + 1);
      continue;
    }
    count += l.split('\n').length;
    lines.push(`        ${l}`);
  }
  lines.push('    }');
  for (const hp of helpers) lines.push('', hp);
  lines.push('}', '');
  return { source: lines.join('\n'), marks, lastLine: head.split('\n').length };
}

// ---------------------------------------------------------------------------------------------
// Example inputs

function example(type: string, name: string): Value {
  const n = (x: number) => new Num(String(x));
  const ints = (xs: number[]) => xs.map(n);
  const byName: Record<string, Value> = { target: n(9), k: n(2), n: n(5) };
  const kind = kindOf(type);
  if (!kind) return null;
  if ('boxed' in kind && kind.k !== 'String' && name in byName && byName[name] instanceof Num && kind.k !== 'char' && kind.k !== 'boolean') {
    return byName[name];
  }
  switch (kind.k) {
    case 'int': case 'long': case 'short': case 'byte': return n(3);
    case 'double': case 'float': return new Num('2.5');
    case 'boolean': return true;
    case 'char': return 'a';
    case 'String': return name === 's' || name === 'str' ? 'abcabcbb' : 'hello';
    case 'TreeNode': return ints([4, 2, 7, 1, 3, 6, 9]);
    case 'ListNode': return ints([1, 2, 3, 4, 5]);
    case 'array':
    case 'list': {
      const of = kind.of;
      if (of.k === 'array' || of.k === 'list') {
        const inner = 'of' in of ? of.of : of;
        if ('boxed' in inner && inner.k === 'char') return [['1', '1', '0'], ['0', '1', '0'], ['0', '0', '1']];
        if ('boxed' in inner && inner.k === 'String') return [['a', 'b'], ['c']];
        return [ints([1, 2, 3]), ints([4, 5, 6]), ints([7, 8, 9])];
      }
      if ('boxed' in of && of.k === 'String') return ['eat', 'tea', 'tan', 'ate', 'nat', 'bat'];
      if ('boxed' in of && of.k === 'char') return ['h', 'e', 'l', 'l', 'o'];
      if ('boxed' in of && of.k === 'boolean') return [true, false, true];
      if (of.k === 'TreeNode' || of.k === 'ListNode') return [ints([1, 2]), ints([3])];
      return name === 'nums' && type === 'int[]' ? ints([2, 7, 11, 15]) : ints([3, 1, 4, 1, 5, 9, 2, 6]);
    }
  }
}

/** A starting input for the detected method or class, in LeetCode's format. */
export function defaultInput(h: Harness): string {
  if (h.kind === 'method') return h.method.params.map((p) => show(example(p.type, p.name))).join('\n');
  if (h.kind === 'design') {
    const c = h.classes.find((x) => x.name === h.cls)!;
    const ctor = c.ctors[0] ?? [];
    const methods = c.methods.filter((m) => m.isPublic && !m.isStatic);
    const ops = [c.name, ...methods.map((m) => m.name)];
    const args = [ctor, ...methods.map((m) => m.params)].map((ps) => ps.map((p) => example(p.type, p.name)));
    return `${show(ops)}\n${show(args)}`.replace(/,/g, ', ');
  }
  return '';
}
