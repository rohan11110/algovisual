import { useEffect } from 'react';

interface Props {
  step: number;
  count: number;
  onStep: (step: number) => void;
  playing: boolean;
  onPlaying: (playing: boolean) => void;
  speed: number;
  onSpeed: (speed: number) => void;
}

export const SPEEDS = [
  { label: '0.5×', ms: 1200 },
  { label: '1×', ms: 600 },
  { label: '2×', ms: 300 },
  { label: '4×', ms: 120 },
  { label: '10×', ms: 40 },
];

function typing(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null;
  if (!el) return false;
  if (el.closest('.cm-editor')) return el.closest('.cm-editor.viewing, .editor.viewing') === null;
  return el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable;
}

/** Step buttons, a slider and play, with the arrow keys and Home/End bound to them. */
export function Controls({ step, count, onStep, playing, onPlaying, speed, onSpeed }: Props) {
  const last = count - 1;
  const go = (s: number) => onStep(Math.max(0, Math.min(last, s)));

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (typing(e.target) || e.metaKey || e.ctrlKey || e.altKey) return;
      const map: Record<string, number> = { ArrowLeft: step - 1, ArrowRight: step + 1, Home: 0, End: last };
      if (e.key in map) {
        e.preventDefault();
        onPlaying(false);
        go(map[e.key]);
      } else if (e.key === ' ') {
        e.preventDefault();
        onPlaying(!playing);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  });

  return (
    <div className="controls">
      <div className="buttons">
        <button title="First step (Home)" onClick={() => go(0)} disabled={step <= 0}>
          ⏮
        </button>
        <button title="Back (←)" onClick={() => go(step - 1)} disabled={step <= 0}>
          ◀ Back
        </button>
        <button
          className="primary play"
          title="Play / pause (space)"
          onClick={() => {
            if (!playing && step >= last) go(0);
            onPlaying(!playing);
          }}
          disabled={count <= 1}
        >
          {playing ? '❚❚ Pause' : '▶ Play'}
        </button>
        <button title="Forward (→)" onClick={() => go(step + 1)} disabled={step >= last}>
          Forward ▶
        </button>
        <button title="Last step (End)" onClick={() => go(last)} disabled={step >= last}>
          ⏭
        </button>
        <select value={speed} onChange={(e) => onSpeed(Number(e.target.value))} title="Playback speed">
          {SPEEDS.map((s) => (
            <option key={s.ms} value={s.ms}>
              {s.label}
            </option>
          ))}
        </select>
      </div>
      <div className="slider-row">
        <input
          type="range"
          min={0}
          max={Math.max(0, last)}
          value={step}
          onChange={(e) => {
            onPlaying(false);
            go(Number(e.target.value));
          }}
          aria-label="Step"
        />
        <span className="step-count">
          Step {count === 0 ? 0 : step + 1} of {count}
        </span>
      </div>
    </div>
  );
}
