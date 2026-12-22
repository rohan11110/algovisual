import type { ChainModel } from '../engine/types';
import { useStage } from './useStage';

/** Linked lists: one row per chain, with the variables that hold a node above it. */
export function Chain({ model }: { model: ChainModel }) {
  const { ref } = useStage();
  if (model.chains.length === 0) return <div className="stage-empty">No nodes yet.</div>;
  return (
    <div className="stage-scroll" ref={ref}>
      {model.chains.map((c) => (
        <div key={c.nodes[0]?.id ?? 'empty'} className="vchain">
          {c.nodes.map((n) => (
            <div key={n.id} className="vlink">
              <div className="vlink-node">
                <span className="vptr">{n.pointers.join(', ') || ' '}</span>
                <span className={['vcell', ...n.marks].join(' ')} data-current={n.marks.includes('current') ? '' : undefined}>
                  {n.label}
                </span>
              </div>
              <span className="varrow">{c.double ? '⇄' : '→'}</span>
            </div>
          ))}
          <span className={`vend ${c.end.kind}`}>
            {c.end.kind === 'null' ? 'null' : c.end.kind === 'cycle' ? `↩ back to ${c.end.label}` : `node ${c.end.label} of a list already shown`}
          </span>
        </div>
      ))}
    </div>
  );
}
