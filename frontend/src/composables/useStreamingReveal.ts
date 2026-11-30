import { onScopeDispose, readonly, ref, watch, type Ref } from "vue";

const HIGH_SURROGATE_MIN = 0xd800;
const HIGH_SURROGATE_MAX = 0xdbff;
const MIN_SPEED = 40;
const CATCH_UP_MS = 300;
const MAX_FRAME_MS = 250;

/**
 * Reveals streaming text at an even pace.
 *
 * Source updates are merged per animation frame. Each appended chunk sets a
 * constant speed that clears the current backlog within CATCH_UP_MS, so a large
 * chunk does not appear all at once and the reveal never falls far behind.
 */
export function useStreamingReveal(source: () => string): Readonly<Ref<string>> {
  // Text already present on mount, such as a reopened panel mid-reply, shows at once.
  let text = source();
  let position = text.length;
  const shown = ref(text);
  let speed = MIN_SPEED;
  let frame = 0;
  let last = 0;

  function step(now: number) {
    frame = 0;
    // Frame timestamps can precede the performance.now() taken in start().
    const elapsed = Math.min(Math.max(now - last, 0), MAX_FRAME_MS);
    last = now;
    position = Math.min(text.length, position + (speed * elapsed) / 1000);
    let cut = Math.floor(position);
    const code = text.charCodeAt(cut - 1);
    if (code >= HIGH_SURROGATE_MIN && code <= HIGH_SURROGATE_MAX) cut -= 1;
    shown.value = text.slice(0, cut);
    if (position < text.length) frame = requestAnimationFrame(step);
  }

  function start() {
    if (frame) return;
    last = performance.now();
    frame = requestAnimationFrame(step);
  }

  function stop() {
    if (frame) cancelAnimationFrame(frame);
    frame = 0;
  }

  watch(source, (value) => {
    const appended = value.startsWith(text);
    text = value;
    if (!appended) {
      // A rewritten or cleared draft is shown as is.
      position = value.length;
      shown.value = value;
      stop();
      return;
    }
    speed = Math.max(MIN_SPEED, ((value.length - position) * 1000) / CATCH_UP_MS);
    start();
  });

  onScopeDispose(stop);

  return readonly(shown);
}
