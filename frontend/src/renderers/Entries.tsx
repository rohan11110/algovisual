import type { EntriesModel } from '../engine/types';
import { useStage } from './useStage';

/** Maps: keys and values, with the key that was just stored or looked up. */
export function Entries({ model }: { model: EntriesModel }) {
  const { ref } = useStage();
  if (model.maps.length === 0) return <div className="stage-empty">Not created yet.</div>;
  return (
    <div className="stage-scroll" ref={ref}>
      {model.maps.map((m, i) => (
        <div key={i} className="vtable">
          <div className="vname">
            {model.maps.length > 1 ? `${m.name} ` : ''}
            <span className="muted">{m.entries.length} {m.entries.length === 1 ? 'entry' : 'entries'}</span>
          </div>
          {m.entries.length === 0 ? (
            <div className="stage-empty">empty</div>
          ) : (
            <table className="ventries">
              <thead>
                <tr>
                  <th scope="col">key</th>
                  <th scope="col">value</th>
                </tr>
              </thead>
              <tbody>
                {m.entries.map((e, k) => (
                  <tr key={k} className={e.marks.join(' ')} data-current={e.marks.length > 0 ? '' : undefined}>
                    <td>{e.key}</td>
                    <td>{e.value}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {m.missing !== null ? <div className="vcaption">{m.missing} is not a key here.</div> : null}
        </div>
      ))}
    </div>
  );
}
