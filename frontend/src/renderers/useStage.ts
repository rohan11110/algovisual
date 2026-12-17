import { useLayoutEffect, useRef, useState } from 'react';

/** A scrolling box that knows its width and keeps the element marked data-current in sight. */
export function useStage(): { ref: React.RefObject<HTMLDivElement | null>; width: number } {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  useLayoutEffect(() => {
    const box = ref.current;
    if (!box) return;
    const ro = new ResizeObserver(() => setWidth(box.clientWidth));
    ro.observe(box);
    setWidth(box.clientWidth);
    return () => ro.disconnect();
  }, []);
  // Only this box scrolls: scrollIntoView would move the whole page as well.
  useLayoutEffect(() => {
    const box = ref.current;
    const el = box?.querySelector('[data-current]');
    if (!box || !el) return;
    const b = box.getBoundingClientRect();
    const r = el.getBoundingClientRect();
    const edge = 24;
    if (r.left < b.left + edge) box.scrollLeft -= b.left + edge - r.left;
    else if (r.right > b.right - edge) box.scrollLeft += r.right - b.right + edge;
    if (r.top < b.top + edge) box.scrollTop -= b.top + edge - r.top;
    else if (r.bottom > b.bottom - edge) box.scrollTop += r.bottom - b.bottom + edge;
  });
  return { ref, width };
}

/** Shrinks a drawing that is wider than its box, but never so far that its text cannot be read. */
export const fit = (width: number, box: number) => (box > 0 && width > box ? Math.max(0.6, box / width) : 1);
