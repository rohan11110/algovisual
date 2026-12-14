export interface Rect {
  x: number;
  y: number;
  width: number;
  height: number;
}

const INSET = 8;

const clamp = (v: number, lo: number, hi: number) => (lo > hi ? (lo + hi) / 2 : Math.max(lo, Math.min(hi, v)));

/**
 * An SVG path from the centre of a reference dot to the nearest edge of the target box, leaving the
 * dot along the axis it travels most and entering the box square to that edge.
 */
export function arrowPath(src: Rect, target: Rect): string {
  const sx = src.x + src.width / 2;
  const sy = src.y + src.height / 2;
  const left = target.x;
  const right = target.x + target.width;
  const top = target.y;
  const bottom = target.y + target.height;

  // A reference to the object it sits in: a small loop out to the right and back in at the top.
  if (sx >= left && sx <= right && sy >= top && sy <= bottom) {
    const ex = clamp(sx + 24, left + INSET, right - INSET);
    return `M${f(sx)},${f(sy)} C${f(right + 40)},${f(sy)} ${f(right + 40)},${f(top - 30)} ${f(ex)},${f(top)}`;
  }

  // Distance outside the box along each axis decides which edge the arrow enters.
  const dxOut = sx < left ? left - sx : sx > right ? sx - right : 0;
  const dyOut = sy < top ? top - sy : sy > bottom ? sy - bottom : 0;

  if (dxOut >= dyOut) {
    const ex = sx < left ? left : right;
    const ey = clamp(sy, top + INSET, bottom - INSET);
    const mid = (ex - sx) / 2;
    return `M${f(sx)},${f(sy)} C${f(sx + mid)},${f(sy)} ${f(ex - mid)},${f(ey)} ${f(ex)},${f(ey)}`;
  }
  const ey = sy < top ? top : bottom;
  const ex = clamp(sx, left + INSET, right - INSET);
  const mid = (ey - sy) / 2;
  return `M${f(sx)},${f(sy)} C${f(sx)},${f(sy + mid)} ${f(ex)},${f(ey - mid)} ${f(ex)},${f(ey)}`;
}

function f(n: number): string {
  return String(Math.round(n * 10) / 10);
}
