// What the problem statement suggests. It looks for the general vocabulary of data structures and
// techniques, never for particular questions. Its signals only support or decide between readings
// the code allows; they cannot produce a view on their own.

import type { ViewKind } from './types';

export interface ProblemSignal {
  kind: ViewKind;
  /** 0 to 1. */
  weight: number;
  phrase: string;
}

const RULES: [ViewKind, number, RegExp][] = [
  ['graph', 0.9, /\b(un)?directed (acyclic )?graph\b|\bgraph\b/i],
  ['graph', 0.8, /\badjacency (matrix|list)\b|\bconnected components?\b|\btopological\b/i],
  ['graph', 0.6, /\b(edges?|vertex|vertices|prerequisites?|neighbou?rs? of (a |each |the )?node|directly connected|isConnected)\b/i],
  ['graph', 0.5, /\b(shortest|cheapest) (path|route)s? (from|between)\b|\b(cities|nodes|computers|servers) (are )?(connected|numbered|labell?ed)\b/i],
  ['grid', 0.8, /\b\w+ x \w+ (binary |2d |integer |character )*(grid|board|maze|map|image)\b|\bgrid\b|\bmaze\b/i],
  ['grid', 0.7, /\b(adjacent|neighbou?ring) cells?\b|\b(4|four|8|eight)[- ]direction(s|ally|al)?\b|\bhorizontally (or|and) vertically\b/i],
  ['grid', 0.5, /\b(islands?|flood fill|obstacles?)\b/i],
  ['dp', 0.8, /\bdynamic programming\b|\bmemoi[sz]ation\b/i],
  ['dp', 0.6, /\b(number of|how many) (distinct |different |unique |possible )*ways\b|\b(unique|distinct) paths\b/i],
  ['dp', 0.5, /\b(minimum|maximum|max|min|fewest|largest|longest|least) (\w+ ){0,3}(cost|sum|profit|number|amount|length|subsequence|substring|path sum|operations|value)\b|\bsubsequence\b|\bknapsack\b/i],
  ['tree', 0.9, /\bbinary (search )?tree\b|\bbst\b|\btrie\b|\bprefix tree\b/i],
  ['tree', 0.6, /\b(root node|subtrees?|leaf nodes?|root of (a|the))\b/i],
  ['linkedList', 0.9, /\blinked[- ]lists?\b/i],
  ['recursion', 0.6, /\bbacktrack(ing)?\b|\brecurs(ion|ive|ively)\b|\ball (possible )?(permutations|combinations|subsets)\b|\bdivide and conquer\b/i],
  ['heap', 0.8, /\bpriority queue\b|\bheap\b/i],
  ['heap', 0.5, /\bk(th)? (largest|smallest|closest|most frequent)\b|\btop k\b/i],
  ['stack', 0.8, /\b(monotonic )?stacks?\b/i],
  ['stack', 0.5, /\b(valid |balanced )?(parentheses|brackets)\b/i],
  ['text', 0.6, /\bpalindrom(e|es|ic)\b|\bsubstrings?\b|\banagrams?\b/i],
  ['text', 0.4, /\bstrings?\b/i],
  ['queue', 0.7, /\bqueues?\b|\bfirst[- ]in[- ]first[- ]out\b|\bbreadth[- ]first\b/i],
  ['map', 0.5, /\bhash ?(map|table)\b|\bfrequenc(y|ies)\b|\banagrams?\b/i],
  ['matrix', 0.6, /\bmatrix\b|\b(rotate|transpose|spiral)\b/i],
  ['array', 0.4, /\barray\b|\bsort(ed|ing)?\b|\bbinary search\b|\btwo pointers\b|\bsliding window\b/i],
];

/** The strongest signal per kind of view, strongest first. */
export function readProblem(text: string): ProblemSignal[] {
  const best = new Map<ViewKind, ProblemSignal>();
  for (const [kind, weight, pattern] of RULES) {
    const m = pattern.exec(text);
    if (!m) continue;
    const old = best.get(kind);
    if (!old || old.weight < weight) best.set(kind, { kind, weight, phrase: m[0].trim() });
  }
  return [...best.values()].sort((a, b) => b.weight - a.weight);
}
