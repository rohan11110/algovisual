# Trace format, version 1

`GET /api/v1/runs/{id}` returns the run, and when it has finished, its `result`:

```json
{
  "id": "b004307c-...",
  "status": "completed",
  "createdAt": "2026-12-08T12:01:44Z",
  "finishedAt": "2026-12-08T12:01:46Z",
  "result": {
    "version": 1,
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
    "timing": { "compileMs": 421, "runMs": 126 }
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
| `lambda` | `class` only |
| `opaque` | `class` only: other JDK objects (Scanner, Random, exceptions, ...) |

The backend never declares something a tree, list or graph: two reference fields might be a tree
or a doubly linked list. That choice belongs to the frontend (a generic graph with a user override).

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

## Known limits of version 1

- Only the main thread is recorded; programs are assumed single-threaded.
- Changes made inside JDK code are seen at the next step, not at the exact moment.
- Fields of JDK objects other than collections and string builders are not shown.
- Writes to a field *before* `super(...)` in a constructor (Java 25) are not separate events; they
  are already present in the object's `new` snapshot.
- A collection wrapper around a user-defined collection (e.g. `Collections.unmodifiableList(myList)`)
  is read through the wrapper, which can run user code; such reads are not recorded.
