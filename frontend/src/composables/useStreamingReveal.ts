import { onScopeDispose, readonly, ref, watch, type Ref } from "vue";

const HIGH_SURROGATE_MIN = 0xd800;
const HIGH_SURROGATE_MAX = 0xdbff;
const MIN_SPEED = 40;
const CATCH_UP_MS = 300;
const MAX_FRAME_MS = 250;

/**
 * Reveals streaming text at an even pace.
 *
 * Source updates are merged per animation frame, and the remaining backlog
 * sets the playback speed, so a large chunk does not appear all at once.
 */
export function useStreamingReveal(source: () => string): Readonly<Ref<string>> {
  const initial = source();
  const shown = ref(initial);
  let position = initial.length;
  let previous = initial;
  let text = initial;
  let frame = 0;
  let last = 0;

  function step(now: number) {
    frame = 0;
    const elapsed = Math.min(now - last, MAX_FRAME_MS);
    last = now;
    const backlog = text.length - position;
    const speed = Math.max(MIN_SPEED, (backlog * 1000) / CATCH_UP_MS);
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

  watch(
    source,
    (value) => {
      const appended = value.startsWith(previous);
      previous = value;
      text = value;
      if (!value) {
        position = 0;
        shown.value = "";
        stop();
        return;
      }
      if (!appended) {
        position = value.length;
        shown.value = value;
        stop();
        return;
      }
      start();
    },
    { immediate: true },
  );

  onScopeDispose(stop);

  return readonly(shown);
}
