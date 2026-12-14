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

interface Props {
  value: string;
  onChange: (value: string) => void;
  editable: boolean;
  marks: Marks;
}

export function CodeEditor({ value, onChange, editable, marks }: Props) {
  const ref = useRef<ReactCodeMirrorRef>(null);
  const extensions = useMemo<Extension[]>(() => [java(), marksField, lineDecorations, stepGutter], []);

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
