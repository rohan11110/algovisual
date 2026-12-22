import type { Cell, TableModel, TablesModel } from '../engine/types';
import { useStage } from './useStage';

const TINTS = 5;

export function cellClass(cell: Cell): string {
  return ['vcell', ...cell.marks].join(' ');
}

/** Arrays, matrices, DP tables and grids: cells with their indexes and the variables that point at them. */
export function Tables({ model }: { model: TablesModel }) {
  const { ref } = useStage();
  if (model.tables.length === 0) return <div className="stage-empty">Not created yet.</div>;
  return (
    <div className="stage-scroll" ref={ref}>
      {model.tables.map((t, i) => (
        <Table key={`${t.name}-${i}`} table={t} named={model.tables.length > 1} />
      ))}
    </div>
  );
}

function Table({ table: t, named }: { table: TableModel; named: boolean }) {
  const width = Math.max(0, ...t.rows.map((r) => r.length));
  const columns = Array.from({ length: width }, (_, i) => i);
  const anyRow = Object.keys(t.rowPointers).length > 0;
  // A pointer one past the end ("j == a.length") still has a place.
  const past = t.colPointers[width] !== undefined;
  const tints = new Map<string, number>();
  if (t.tint) for (const c of t.rows.flat()) if (!tints.has(c.text)) tints.set(c.text, tints.size % TINTS);
  return (
    <div className="vtable">
      {named ? <div className="vname">{t.name}</div> : null}
      {width === 0 ? (
        <div className="stage-empty">empty</div>
      ) : (
        <table className={t.flat ? 'cells-table flat' : 'cells-table'}>
          <thead>
            <tr>
              {t.flat ? null : <th />}
              {columns.map((c) => (
                <th key={c} scope="col">
                  {t.colNames?.[c] ?? c}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {t.rows.map((row, r) => (
              <tr key={r}>
                {t.flat ? null : (
                  <th scope="row">
                    {anyRow ? <span className="vptr">{t.rowPointers[r]?.join(', ') ?? ''}</span> : null} {t.rowNames?.[r] ?? r}
                  </th>
                )}
                {row.map((cell, c) => (
                  <td
                    key={c}
                    className={`${cellClass(cell)}${t.tint ? ` tint-${tints.get(cell.text)}` : ''}`}
                    data-current={cell.marks.includes('current') || cell.marks.includes('changed') ? '' : undefined}
                  >
                    {cell.text}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
          <tfoot>
            <tr>
              {t.flat ? null : <th />}
              {columns.map((c) => (
                <th key={c}>{t.colPointers[c]?.map((n) => <div key={n} className="vptr">↑ {n}</div>)}</th>
              ))}
              {past ? <th>{t.colPointers[width].map((n) => <div key={n} className="vptr">↑ {n}</div>)}</th> : null}
            </tr>
          </tfoot>
        </table>
      )}
      {t.caption ? <div className="vcaption">{t.caption}</div> : null}
      {t.clipped ? <div className="vcaption">Only the first part is drawn.</div> : null}
    </div>
  );
}
