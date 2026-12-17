import { useEffect, useMemo, useRef } from 'react';
import CodeMirror, { type ReactCodeMirrorRef } from '@uiw/react-codemirror';
import { java } from '@codemirror/lang-java';
import { RangeSetBuilder, StateEffect, StateField, type Extension } from '@codemirror/state';
import { Decoration, EditorView, GutterMarker, gutter, type DecorationSet } from '@codemirror/view';

export interface Marks {
  /** The line about to run. */
  next: number | null;
  /** The line that just ran. */
  prev: number | null;
  errors: number[];
  /** How many times each line ran, while a run is shown. */
  hits?: Map<number, number>;
}

const NO_MARKS: Marks = { next: null, prev: null, errors: [] };

const setMarks = StateEffect.define<Marks>();

const marksField = StateField.define<Marks>({
  create: () => NO_MARKS,
  update(value, tr) {
    for (const e of tr.effects) if (e.is(setMarks)) return e.value;
    return value;
  },
});

const lineDecorations = EditorView.decorations.compute([marksField], (state) => {
  const m = state.field(marksField);
  const byLine = new Map<number, string>();
  for (const l of m.errors) byLine.set(l, 'cm-line-error');
  if (m.prev !== null && m.prev !== m.next) byLine.set(m.prev, 'cm-line-prev');
  if (m.next !== null) byLine.set(m.next, 'cm-line-next');
  for (const l of m.hits?.keys() ?? []) byLine.set(l, `${byLine.get(l) ?? ''} cm-line-ran`.trim());
  const builder = new RangeSetBuilder<Decoration>();
  for (const l of [...byLine.keys()].sort((a, b) => a - b)) {
    if (l < 1 || l > state.doc.lines) continue;
    const line = state.doc.line(l);
    builder.add(line.from, line.from, Decoration.line({ class: byLine.get(l)! }));
  }
  return builder.finish() as DecorationSet;
});

class ArrowMarker extends GutterMarker {
  constructor(readonly kind: 'next' | 'prev' | 'error') {
    super();
  }
  eq(other: ArrowMarker) {
    return other.kind === this.kind;
  }
  toDOM() {
    const el = document.createElement('span');
    el.className = `step-arrow ${this.kind}`;
    el.textContent = this.kind === 'error' ? '✕' : '➜';
    return el;
  }
}

const stepGutter = gutter({
  class: 'cm-step-gutter',
  markers: (view) => {
    const m = view.state.field(marksField);
    const byLine = new Map<number, ArrowMarker>();
    for (const l of m.errors) byLine.set(l, new ArrowMarker('error'));
    if (m.prev !== null && m.prev !== m.next) byLine.set(m.prev, new ArrowMarker('prev'));
    if (m.next !== null) byLine.set(m.next, new ArrowMarker('next'));
    const builder = new RangeSetBuilder<GutterMarker>();
    for (const l of [...byLine.keys()].sort((a, b) => a - b)) {
      if (l < 1 || l > view.state.doc.lines) continue;
      builder.add(view.state.doc.line(l).from, view.state.doc.line(l).from, byLine.get(l)!);
    }
    return builder.finish();
  },
  initialSpacer: () => new ArrowMarker('next'),
});

class HitsMarker extends GutterMarker {
  constructor(
    readonly count: number,
    /** 0 to 4: how busy the line is next to the busiest one. */
    readonly heat: number,
  ) {
    super();
  }
  eq(other: HitsMarker) {
    return other.count === this.count && other.heat === this.heat;
  }
  toDOM() {
    const el = document.createElement('span');
    el.className = `hits heat-${this.heat}`;
    el.textContent = `${this.count}×`;
    el.title = `This line ran ${this.count === 1 ? 'once' : `${this.count} times`}. Click to go to the next time.`;
    return el;
  }
}

const lineOf = (view: EditorView, pos: number) => view.state.doc.lineAt(pos).number;

/** How often each line ran, and clicks on lines. The click handler may change without a new editor. */
function runs(onLine: { current: ((line: number) => void) | undefined }): Extension {
  return [
    gutter({
      class: 'cm-hits-gutter',
      markers: (view) => {
        const { hits } = view.state.field(marksField);
        const builder = new RangeSetBuilder<GutterMarker>();
        const most = Math.max(1, ...(hits?.values() ?? []));
        for (const l of [...(hits?.keys() ?? [])].sort((a, b) => a - b)) {
          if (l < 1 || l > view.state.doc.lines) continue;
          const n = hits!.get(l)!;
          const from = view.state.doc.line(l).from;
          builder.add(from, from, new HitsMarker(n, most < 2 ? 0 : Math.round((4 * Math.log(n)) / Math.log(most))));
        }
        return builder.finish();
      },
      domEventHandlers: {
        click: (view, line) => {
          onLine.current?.(lineOf(view, line.from));
          return true;
        },
      },
    }),
    EditorView.domEventHandlers({
      click: (e, view) => {
        // Dragging over code selects it for copying, as anywhere else.
        if (!onLine.current || !(e.target as HTMLElement).closest('.cm-line') || !window.getSelection()?.isCollapsed) return false;
        const pos = view.posAtCoords({ x: e.clientX, y: e.clientY });
        if (pos !== null) onLine.current(lineOf(view, pos));
        return false;
      },
    }),
  ];
}

interface Props {
  value: string;
  onChange: (value: string) => void;
  editable: boolean;
  marks: Marks;
  onLine?: (line: number) => void;
}

export function CodeEditor({ value, onChange, editable, marks, onLine }: Props) {
  const ref = useRef<ReactCodeMirrorRef>(null);
  const clicked = useRef(onLine);
  clicked.current = onLine;
  const extensions = useMemo<Extension[]>(() => [java(), marksField, lineDecorations, stepGutter, runs(clicked)], []);

  useEffect(() => {
    const view = ref.current?.view;
    if (!view) return;
    const effects: StateEffect<unknown>[] = [setMarks.of(marks)];
    const focus = marks.next ?? marks.errors[0] ?? null;
    if (focus !== null && focus >= 1 && focus <= view.state.doc.lines) {
      effects.push(EditorView.scrollIntoView(view.state.doc.line(focus).from, { y: 'nearest', yMargin: 48 }));
    }
    view.dispatch({ effects });
  }, [marks]);

  return (
    <CodeMirror
      ref={ref}
      value={value}
      onChange={onChange}
      editable={editable}
      readOnly={!editable}
      extensions={extensions}
      basicSetup={{ highlightActiveLine: editable, highlightActiveLineGutter: editable, foldGutter: false }}
      height="100%"
      className={`editor${editable ? '' : ' viewing'}`}
      onCreateEditor={(view) => view.dispatch({ effects: setMarks.of(marks) })}
    />
  );
}
