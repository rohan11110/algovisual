import type { TreeModel } from '../engine/types';
import { fit, useStage } from './useStage';

const H = 30;

/** Anything with one parent per node: trees, heaps and calls of a recursive method. */
export function Tree({ model: t }: { model: TreeModel }) {
  const { ref, width } = useStage();
  const at = new Map(t.nodes.map((n) => [n.id, n]));
  if (t.nodes.length === 0) return <div className="stage-empty">{t.caption ?? 'Nothing to draw yet.'}</div>;
  const w = Math.max(60, t.width);
  const scale = fit(w, width);
  return (
    <div className="stage-scroll" ref={ref}>
      <svg className="vsvg" viewBox={`0 0 ${w} ${t.height}`} width={w * scale} height={t.height * scale} role="img" aria-label={`Tree with ${t.nodes.length} nodes`}>
        {t.nodes.map((n) => {
          const p = n.parent !== null ? at.get(n.parent) : undefined;
          if (!p) return null;
          return (
            <g key={`e-${n.id}`}>
              <line className={`gedge${n.marks.includes('path') || n.marks.includes('current') ? ' path' : ''}`} x1={p.x} y1={p.y + H / 2} x2={n.x} y2={n.y - H / 2} />
              {n.edge ? (
                <text className="glabel edge" x={(p.x + n.x) / 2 + (n.x < p.x ? -9 : 9)} y={(p.y + n.y) / 2 + 8}>
                  {n.edge}
                </text>
              ) : null}
            </g>
          );
        })}
        {t.nodes.map((n) => (
          <g key={n.id} className={`gnode ${n.marks.join(' ')}`} data-current={n.marks.includes('current') ? '' : undefined}>
            <rect x={n.x - n.width / 2} y={n.y - H / 2} width={n.width} height={H} rx={H / 2} />
            <text x={n.x} y={n.y + 4.5}>
              {n.label}
            </text>
            {n.note ? (
              <text className="gnote" x={n.x} y={n.y + H / 2 + 13}>
                {n.note}
              </text>
            ) : null}
            {n.pointers.length > 0 ? (
              <text className="gptr" x={n.x} y={n.y - H / 2 - 4}>
                {n.pointers.slice(0, 3).join(', ')}
              </text>
            ) : null}
          </g>
        ))}
      </svg>
      {t.caption ? <div className="vcaption">{t.caption}</div> : null}
      {t.clipped ? <div className="vcaption">Too large to draw whole: only the part around the current one is shown.</div> : null}
    </div>
  );
}
