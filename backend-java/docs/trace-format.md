# Trace format, version 4

`GET /api/v1/runs/{id}` returns the run, and when it has finished, its `result`:

```json
{
  "id": "b004307c-...",
  "status": "completed",
  "createdAt": "2026-12-08T12:01:44Z",
  "finishedAt": "2026-12-08T12:01:46Z",
  "result": {
    "version": 3,
    "status": "completed",
    "truncated": false,
    "limit": null,
    "exitCode": 0,
    "stdout": "0 1 2 3 4 5\n",
    "stderr": "",
    "compileErrors": [],
    "error": null,
    "events": [ ... ],
    "warnings": [],
    "timing": { "compileMs": 421, "runMs": 126 },
    "analysis": { ... },
    "counts": []
  }
}
```

| Field | Meaning |
|---|---|
| `status` | `queued`, `running`, `completed`, `compile_error`, `runtime_error`, `timeout`, `limit_exceeded`, `internal_error` |
| `truncated` | The trace stops before the program did (limit, timeout, tracer problem). A partial trace is normal and still replays. |
| `limit` | With `limit_exceeded`: `steps` (10,000 line steps), `depth` (500 calls), `traceSize` (5 MB), `objects` (100,000) |
| `exitCode` | Program exit code. A non-zero code from `System.exit` still gives `completed`. `null` if killed. |
| `compileErrors` | `[{ "line", "column", "message" }]` with `compile_error` |
| `error` | With `runtime_error`: the uncaught exception `{ "type": "java.lang.ArithmeticException", "message": "/ by zero" }` |
| `analysis` | What static analysis of the source found (see below), or `null` when the code did not compile or could not be analyzed |
| `counts` | Only for a counting run (see below): `[{ "line", "steps" }]`. Otherwise empty. |
| `stdout`, `stderr` | Process output, each capped at 64 KB (a warning says when it was cut) |

## Events

`events` is an ordered list of changes. Replaying them from the start rebuilds the program state
at every step; every change carries the `old` value as well, so a client can also step backwards.
`seq` increases strictly.

**Step meaning:** a `line` event marks a line *about to run*; the events after it, up to the next
`line` event, are that line's effects. Several statements on one line are one step.

| Type | Fields | Meaning |
|---|---|---|
| `call` | `frame`, `method`, `depth`, `args`, `this`? | A method starts. `args` maps parameter names to values; `this` is present for instance methods. Constructors report `this` later (see `local`). Static initialisers appear as `Class.<clinit>`. |
| `line` | `frame`, `line` | The frame is about to run this source line. |
| `local` | `frame`, `name`, `value` | A local variable was assigned. In a constructor, `name: "this"` appears once the superclass constructor has run. |
| `return` | `frame`, `value` or `threw: true` | The frame ended. Void methods return `null`. |
| `exception` | `frame`, `class`, `message` | An exception was first seen in this frame (thrown out of it, or caught in it). `message` is `null` when reading it would run user code. |
| `new` | `id`, `kind`, `class`, ... | An object is described for the first time (see below). |
| `arrayWrite` | `id`, `index`, `old`, `value` | One array element changed. Also produced for changes made by JDK code (`Arrays.sort`, `System.arraycopy`), detected at the next step. |
| `fieldWrite` | `id`, `class`, `field`, `old`, `value` | An object field changed. `class` is the class declaring the field. |
| `staticWrite` | `class`, `field`, `old`, `value` | A static field changed. |
| `collectionChange` | `id`, `old`, `value` | A JDK collection's contents changed; both are full content lists (map entries as `[key, value]` pairs). |
| `textChange` | `id`, `old`, `value` | A `StringBuilder`/`StringBuffer` changed. |
| `op` | `id`, `method`, `args`, `result` | User code called a method of a JDK collection (`push`, `poll`, `get`, `containsKey`, ...). If it changed the contents, the `collectionChange` comes immediately before it. |
| `reads` | `cells`: `[[id, index], ...]` | Array elements the line read, in order. Comes before the write or call that used them. |
| `output` | `text` | Text the program printed to stdout, in order with the other events. |

`frame` ids look like `f12`; object ids like `o7`. Ids are never reused within a run.

### Objects (`new`)

An object gets an id and a `new` event the first time the trace refers to it. All `new` events an
event needs come immediately before it; within such a group, a `new` may refer to an id described
later in the same group (this is how cycles and long linked lists are sent without recursion).

| `kind` | Extra fields |
|---|---|
| `array` | `length`, `values` (first 1,000 elements; `truncated: true` if longer) |
| `object` | `fields`: user classes only, superclass fields first |
| `list`, `set`, `deque`, `queue`, `collection` | `size`, `values` (iteration order, first 1,000) |
| `map` | `size`, `entries`: `[[key, value], ...]` |
| `text` | `value` (StringBuilder/StringBuffer contents) |
| any collection or map kind | also `fields`, for a user class that extends a JDK collection |
| `lambda` | `class` only |
| `opaque` | `class` only: other JDK objects (Scanner, Random, exceptions, ...) |

The backend never declares something a tree, list or graph: two reference fields might be a tree
or a doubly linked list. It reports facts; the frontend decides which picture fits
(`frontend/src/engine/classify.ts`) and offers the memory view when it is not sure.

### Values

| Java | JSON |
|---|---|
| `null` | `null` |
| `int`, `short`, `byte` (and boxed) | number |
| `boolean` | `true` / `false` |
| `double`, `float` (finite) | number |
| `NaN`, `±Infinity` | `{"double": "NaN"}`, `{"float": "-Infinity"}` |
| `long` | `{"long": "9223372036854775807"}` (a string: JSON and JavaScript numbers cannot hold every long) |
| `char` | `{"char": "x"}` |
| `String` | string (strings are immutable, so they are sent inline; capped at 10,000 chars) |
| enum constant | `{"enum": "Main$Dir", "name": "NORTH"}` |
| any other object | `{"ref": "o7"}` |

### Example

```json
{"seq":1,"type":"new","id":"o1","kind":"array","class":"java.lang.String[]","length":0,"values":[]}
{"seq":2,"type":"call","frame":"f1","method":"Main.main","depth":1,"args":{"args":{"ref":"o1"}}}
{"seq":3,"type":"line","frame":"f1","line":3}
{"seq":4,"type":"new","id":"o2","kind":"array","class":"int[]","length":3,"values":[0,0,0]}
{"seq":5,"type":"arrayWrite","id":"o2","index":0,"old":0,"value":3}
{"seq":6,"type":"local","frame":"f1","name":"a","value":{"ref":"o2"}}
{"seq":7,"type":"line","frame":"f1","line":4}
{"seq":8,"type":"call","frame":"f2","method":"Main$Node.<init>","depth":2,"args":{"val":1}}
{"seq":9,"type":"line","frame":"f2","line":7}
{"seq":10,"type":"new","id":"o3","kind":"object","class":"Main$Node","fields":{"val":0,"next":null}}
{"seq":11,"type":"local","frame":"f2","name":"this","value":{"ref":"o3"}}
{"seq":12,"type":"fieldWrite","id":"o3","class":"Main$Node","field":"val","old":0,"value":1}
{"seq":13,"type":"return","frame":"f2","value":null}
```

`com.dsaviz.trace.TraceReplayer` is a reference implementation of replaying a trace.

## Analysis

Read from the compiler's syntax tree, after type checking and before the program runs. It describes
what the code does with each variable, and never names a picture. Names match the trace: a method is
`Main.solve`, a nested class `Main$Node`.

| Part | Fields |
|---|---|
| `types` | `name`, `line`, `fields`: `[{name, type, link}]`. `link` is `one` when the field refers to its own class, `many` for an array or collection of it, else `null`. |
| `methods` | `name`, `startLine`, `endLine`, `params`, `selfCalls` (places that call the method itself), `callInLoop`, `mutual` (recursion through other methods) |
| `variables` | `scope` (method, or class for a field), `name`, `type`, `shape`, `line`, `indexes` (per dimension, the integer variables used to index it), `facts` |
| `loops` | `kind`, `startLine`, `endLine`, `bodyLine` (first line of the body), `text` |
| `branches` | `line`, `text`, `thenStart`, `thenEnd`, `elseStart`, `elseEnd` (0 without an `else`) |

`shape`: `scalar`, `text`, `array`, `array2d`, `arrayNd`, `list`, `nestedList`, `linkedList`, `stack`,
`queue`, `deque`, `heap`, `map`, `set`, `node`, `object`.

Each fact has a `kind`, a `line`, the source `text` it was read from, and `vars`:

| Fact | Meaning | `vars` |
|---|---|---|
| `recurrence` | A cell is computed from other cells of the same array | the written cell's indexes |
| `memo` | A cell stores the result of a recursive call | the written cell's indexes |
| `neighbours` | Cells next to the current one are visited | row and column variable, or empty |
| `adjacency` | Looking up one node gives the next nodes | current node, next node, then `matrix`, or the position of the node in an entry such as `[node, weight]`, or `""`; then the collections nodes wait in |
| `edgeList` | Pairs from it are added to an adjacency structure | that structure |
| `visited` | Marks nodes or cells as seen | the node |
| `heapIndex` | Indexed by `2i+1` or `(i-1)/2` | `child` or `parent` |
| `halving` | The search range is halved | middle, low, high |
| `swap` | Elements are moved within it | the indexes |
| `compare` | Elements are compared | the indexes |
| `window` | The size of a range that includes both ends is computed (`right - left + 1`), where `left` is moved along | first position, last position |
| `characters` | A loop goes over `s.toCharArray()`; its reads appear as `reads` of an array no variable holds | the loop's variable |
| `parentLink` | A variable moves to the entry at itself (`x = a[x]`, or a recursive call with `a[x]`) until it reaches a root | that variable, then `self` if a root holds itself or `negative` if it holds a negative number |
| `childPair` | A cell is made from both its children: `2i` and `2i+1`, or `2i+1` and `2i+2` | the cell's index, then the position of the first node (`1` or `0`) |
| `nodeRange` | A recursive method takes a node and the range it stands for, and splits both | method, node, low end, high end, then `closed`, or `open` if the high end is not part of the range |
| `lowbit` | An index moves by its lowest set bit (`i += i & -i`) | the index, `up` or `down`, then the first position (`1` or `0`) |
| `bits` | A number is used as a row of bits | `update` (changed by `&`, `\|`, `^`, `~`), `test`, `lastBit` (`n & 1`), `shift` or `operand`; then the variable that says which bit, or `""` |

For a `text`, `indexes` holds the variables used as positions in `charAt`, `substring`, `deleteCharAt`
and similar calls. Reading a character of a string is not an event.

## Counting runs

`POST /api/v1/runs` with `"mode": "count"` runs the program in the same sandbox without recording
events. It counts steps: a step is a line that runs, or a loop going round. `counts` gives them per line of
`main`, for the code called from that line. A main method that calls a solution once per input size,
each on its own line, measures all sizes in one run. Lines of `main` that did not finish are left out, so a
run that fails, times out or reaches 20 million steps still reports the sizes before that. Work inside JDK
calls (`Arrays.sort`, `substring`) is not counted.

## Known limits of version 4

- Loops and branches are not events. The frontend derives them from the order of `line` events and the
  line ranges in `analysis`. Whether a condition held is left open when its body is on the same line.

- Only the main thread is recorded; programs are assumed single-threaded.
- Changes made inside JDK code are seen at the next step, not at the exact moment.
- Fields of JDK objects other than collections and string builders are not shown.
- Writes to a field *before* `super(...)` in a constructor (Java 25) are not separate events; they
  are already present in the object's `new` snapshot.
- A collection wrapper around a user-defined collection (e.g. `Collections.unmodifiableList(myList)`)
  is read through the wrapper, which can run user code; such reads are not recorded.
