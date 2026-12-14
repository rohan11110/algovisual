import { useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { Frame, ProgramState, StepChanges } from '../trace/replay';
import { shortClass, shortMethod, visibleLocals } from '../trace/replay';
import { buildGraph, isMatrix, layoutGraph, type Layout, type Size } from '../viz/layout';
import { arrowPath, type Rect } from '../viz/arrows';
import { HeapNode } from './HeapNode';
import { ValueView } from './ValueView';

interface Props {
  state: ProgramState;
  changes: StepChanges;
}

interface Arrow {
  d: string;
  changed: boolean;
}

const VISIBLE_FRAMES = 40;

function rectOf(el: Element, base: DOMRect): Rect {
  const r = el.getBoundingClientRect();
  return { x: r.left - base.left, y: r.top - base.top, width: r.width, height: r.height };
}

function sameLayout(a: Layout | null, b: Layout): boolean {
  if (!a || a.width !== b.width || a.height !== b.height || a.positions.size !== b.positions.size) return false;
  for (const [id, p] of b.positions) {
    const q = a.positions.get(id);
    if (!q || Math.abs(q.x - p.x) > 0.5 || Math.abs(q.y - p.y) > 0.5) return false;
  }
  return true;
}

/** The call stack and statics on the left, the heap on the right, arrows drawn over both. */
export function Visualizer({ state, changes }: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const stackRef = useRef<HTMLDivElement>(null);
  const heapRef = useRef<HTMLDivElement>(null);
  const [layout, setLayout] = useState<Layout | null>(null);
  const [arrows, setArrows] = useState<Arrow[]>([]);
  const [svgSize, setSvgSize] = useState<Size>({ width: 0, height: 0 });
  const [showAllFrames, setShowAllFrames] = useState(false);
  const [, setResizeTick] = useState(0);

  const graph = useMemo(() => buildGraph(state), [state]);
  const drawn = useMemo(() => new Set(graph.nodes), [graph]);
  const kinds = useMemo(() => new Map(graph.nodes.map((id) => [id, state.heap.get(id)!.kind as string])), [graph, state]);
  const matrices = useMemo(() => new Set(graph.roots.filter((r) => isMatrix(graph, r, kinds))), [graph, kinds]);

  useLayoutEffect(() => {
    const scroller = scrollRef.current;
    if (!scroller) return;
    const ro = new ResizeObserver(() => setResizeTick((t) => t + 1));
    ro.observe(scroller);
    return () => ro.disconnect();
  }, []);

  // Runs after every render: measure nodes, lay them out, then draw arrows between the placed boxes.
  // Each pass only sets state when the result differs, so this settles in at most three renders.
  useLayoutEffect(() => {
    const scroller = scrollRef.current;
    const content = contentRef.current;
    const heap = heapRef.current;
    const stack = stackRef.current;
    if (!scroller || !content || !heap || !stack) return;

    const sizes = new Map<string, Size>();
    heap.querySelectorAll<HTMLElement>('[data-node]').forEach((el) => {
      sizes.set(el.dataset.node!, { width: el.offsetWidth, height: el.offsetHeight });
    });
    const maxWidth = Math.max(320, scroller.clientWidth - stack.offsetWidth - 64);
    const next = layoutGraph(graph, sizes, maxWidth, kinds);
    if (!sameLayout(layout, next)) {
      setLayout(next);
      return;
    }

    const base = content.getBoundingClientRect();
    const out: Arrow[] = [];
    content.querySelectorAll<HTMLElement>('[data-src]').forEach((src) => {
      const target = heap.querySelector(`[data-node="${CSS.escape(src.dataset.src!)}"]`);
      if (!target) return;
      out.push({ d: arrowPath(rectOf(src, base), rectOf(target, base)), changed: src.dataset.changed === '1' });
    });
    const size = { width: content.scrollWidth, height: content.scrollHeight };
    if (out.length !== arrows.length || out.some((a, i) => a.d !== arrows[i].d || a.changed !== arrows[i].changed)) {
      setArrows(out);
    }
    if (size.width !== svgSize.width || size.height !== svgSize.height) setSvgSize(size);
  });

  const frames = state.stack;
  const hiddenFrames = showAllFrames ? 0 : Math.max(0, frames.length - VISIBLE_FRAMES);
  const statics = groupStatics(state.statics);

  return (
    <div className="viz" ref={scrollRef}>
      <div className="viz-content" ref={contentRef}>
        <div className="stack-col" ref={stackRef}>
          <div className="col-title">Frames</div>
          {statics.length > 0 ? (
            <div className="frame statics">
              <div className="frame-title">Static fields</div>
              <table className="locals">
                <tbody>
                  {statics.map(([cls, name, key]) => (
                    <tr key={key} className={changes.statics.has(key) ? 'changed' : undefined}>
                      <th>
                        <span className="muted">{cls}.</span>
                        {name}
                      </th>
                      <td>
                        <ValueView value={state.statics.get(key)!} state={state} drawn={drawn} changed={changes.statics.has(key)} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : null}
          {hiddenFrames > 0 ? (
            <button className="link more-frames" onClick={() => setShowAllFrames(true)}>
              {hiddenFrames} earlier frames hidden · show all
            </button>
          ) : null}
          {frames.slice(hiddenFrames).map((f, i) => (
            <FrameView
              key={f.id}
              frame={f}
              current={hiddenFrames + i === frames.length - 1}
              state={state}
              changes={changes}
              drawn={drawn}
            />
          ))}
          {frames.length === 0 ? <div className="empty">No frames: the program is not running.</div> : null}
        </div>

        <div className="heap-col">
          <div className="col-title">Objects</div>
          <div
            className="heap"
            ref={heapRef}
            style={{ width: layout?.width ?? 0, height: layout?.height ?? 0 }}
          >
            {graph.nodes.map((id) => {
              const p = layout?.positions.get(id);
              return (
                <div
                  key={id}
                  className="node-pos"
                  style={p ? { left: p.x, top: p.y } : { left: 0, top: 0, visibility: 'hidden' }}
                >
                  <HeapNode
                    object={state.heap.get(id)!}
                    state={state}
                    changes={changes}
                    drawn={drawn}
                    vertical={matrices.has(id)}
                  />
                </div>
              );
            })}
          </div>
          {graph.clipped ? <div className="notice">Only the first {graph.nodes.length} objects are drawn.</div> : null}
        </div>

        <svg className="arrows" width={svgSize.width} height={svgSize.height} aria-hidden="true">
          <defs>
            <marker id="head" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
              <path d="M0,0 L10,5 L0,10 z" className="head" />
            </marker>
            <marker id="head-changed" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
              <path d="M0,0 L10,5 L0,10 z" className="head changed" />
            </marker>
          </defs>
          {arrows.map((a, i) => (
            <path key={i} d={a.d} className={a.changed ? 'edge changed' : 'edge'} markerEnd={a.changed ? 'url(#head-changed)' : 'url(#head)'} />
          ))}
        </svg>
      </div>
    </div>
  );
}

function groupStatics(statics: Map<string, unknown>): [string, string, string][] {
  return [...statics.keys()].map((key) => {
    const dot = key.lastIndexOf('.');
    return [shortClass(key.slice(0, dot)), key.slice(dot + 1), key] as [string, string, string];
  });
}

interface FrameProps {
  frame: Frame;
  current: boolean;
  state: ProgramState;
  changes: StepChanges;
  drawn: Set<string>;
}

function FrameView({ frame, current, state, changes, drawn }: FrameProps) {
  const locals = visibleLocals(frame, state);
  const fresh = changes.frames.has(frame.id);
  return (
    <div className={`frame${current ? ' current' : ''}${fresh ? ' fresh' : ''}`}>
      <div className="frame-title">
        {shortMethod(frame.method)}
        {frame.line > 0 ? <span className="muted"> · line {frame.line}</span> : null}
      </div>
      {locals.length > 0 ? (
        <table className="locals">
          <tbody>
            {locals.map(([name, v]) => {
              const changed = changes.locals.has(`${frame.id}:${name}`);
              return (
                <tr key={name} className={changed ? 'changed' : undefined}>
                  <th>{name}</th>
                  <td>
                    <ValueView value={v} state={state} drawn={drawn} changed={changed} />
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      ) : null}
    </div>
  );
}
