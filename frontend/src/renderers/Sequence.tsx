import type { SequenceModel } from '../engine/types';
import { cellClass } from './Tables';
import { useStage } from './useStage';

/** Stacks (top first, drawn upright), queues (front on the left), lists and sets. */
export function Sequence({ model }: { model: SequenceModel }) {
  const { ref } = useStage();
  if (model.items.length === 0) return <div className="stage-empty">Not created yet.</div>;
  return (
    <div className="stage-scroll" ref={ref}>
      {model.items.map((s, i) => (
        <div key={i} className="vtable">
          <div className="vname">
            {model.items.length > 1 ? `${s.name} ` : ''}
            <span className="muted">size {s.cells.length}</span>
          </div>
          <div className={`vseq ${model.layout}`}>
            {s.cells.length === 0 ? <div className="stage-empty">empty</div> : null}
            {s.cells.map((c, k) => (
              <div key={k} className="vslot">
                <span className={cellClass(c)} data-current={c.marks.includes('changed') ? '' : undefined}>
                  {c.text}
                </span>
                {model.layout === 'stack' && k === 0 ? <span className="vptr">← top</span> : null}
                {model.layout === 'queue' && (k === 0 || k === s.cells.length - 1) ? (
                  <span className="vptr">{s.cells.length === 1 ? 'front, back' : k === 0 ? 'front' : 'back'}</span>
                ) : null}
              </div>
            ))}
          </div>
          {s.note ? <div className="vcaption">{s.note}</div> : null}
        </div>
      ))}
    </div>
  );
}
