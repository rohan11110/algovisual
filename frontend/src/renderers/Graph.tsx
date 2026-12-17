import type { GraphModel } from '../engine/types';
import { fit, useStage } from './useStage';

const R = 20;

/** Nodes and edges, with the current node, the edge being looked along, and what is visited or waiting. */
export function Graph({ model: g }: { model: GraphModel }) {
  const { ref, width } = useStage();
  const at = new Map(g.nodes.map((n) => [n.id, n]));
  const both = new Set(g.edges.map((e) => `${e.from}>${e.to}`));
  const size = {
    width: Math.max(g.width, ...g.nodes.map((n) => n.x + R + 8)),
    height: Math.max(g.height, ...g.nodes.map((n) => n.y + R + 8)),
  };
  const scale = fit(size.width, width);
  if (g.nodes.length === 0) return <div className="stage-empty">No nodes yet.</div>;
  return (
    <div className="stage-scroll" ref={ref}>
      <svg className="vsvg" viewBox={`0 0 ${size.width} ${size.height}`} width={size.width * scale} height={size.height * scale} role="img" aria-label={`Graph with ${g.nodes.length} nodes and ${g.edges.length} edges`}>
        <defs>
          {['', 'visited', 'current'].map((m) => (
            <marker key={m} id={`tip-${m}`} viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto">
              <path d="M0,0 L10,5 L0,10 z" className={`gtip ${m}`} />
            </marker>
          ))}
        </defs>
        {g.edges.map((e, i) => {
          const a = at.get(e.from);
          const b = at.get(e.to);
          if (!a || !b) return null;
          const cls = e.marks.join(' ');
          if (a === b) {
            return <path key={i} className={`gedge ${cls}`} d={`M${a.x - 10},${a.y - R + 3} C${a.x - 30},${a.y - 56} ${a.x + 30},${a.y - 56} ${a.x + 10},${a.y - R + 3}`} />;
          }
          const d = Math.max(1, Math.hypot(b.x - a.x, b.y - a.y));
          const ux = (b.x - a.x) / d;
          const uy = (b.y - a.y) / d;
          // Two directed edges between the same nodes are bent apart.
          const bend = g.directed && both.has(`${e.to}>${e.from}`) ? 14 : 0;
          const mx = (a.x + b.x) / 2 - uy * bend;
          const my = (a.y + b.y) / 2 + ux * bend;
          const gap = R + (g.directed ? 3 : 0);
          return (
            <g key={i}>
              <path
                className={`gedge ${cls}`}
                d={`M${a.x + ux * R},${a.y + uy * R} Q${mx},${my} ${b.x - ux * gap},${b.y - uy * gap}`}
                markerEnd={g.directed ? `url(#tip-${e.marks[0] ?? ''})` : undefined}
              />
              {e.label !== null ? (
                <text className="glabel" x={mx - uy * 10} y={my + ux * 10 + 4}>
                  {e.label}
                </text>
              ) : null}
            </g>
          );
        })}
        {g.nodes.map((n) => (
          <g key={n.id} className={`gnode ${n.marks.join(' ')}`} data-current={n.marks.includes('current') ? '' : undefined}>
            <circle cx={n.x} cy={n.y} r={R} />
            <text x={n.x} y={n.y + 4.5}>
              {n.label.length > 5 ? `${n.label.slice(0, 4)}…` : n.label}
            </text>
            {n.label.length > 5 ? <title>{n.label}</title> : null}
          </g>
        ))}
      </svg>
      {g.caption ? <div className="vcaption">{g.caption}</div> : null}
      {g.waiting.length > 0 ? <div className="vcaption">Waiting: {g.waiting.join(', ')}</div> : null}
    </div>
  );
}
