# DEADSHOT Wake-Word Runtime Fix

## Finding

The previous `SherpaWakeWordProcessor` used a single `framePending` flag. While one native decode was running, every incoming 100 ms microphone frame was discarded. On a device where inference takes longer than the capture interval, the recognizer therefore received discontinuous audio and could miss the owner saying "Deadshot".

The CI-generated BPE keyword file and pinned model asset prove packaging and token provenance only; they do not prove wake-word accuracy.

## Change

- Replace silent per-frame drops with a dedicated single-worker drain and a bounded queue of 10 frames (about one second at the current 100 ms capture interval).
- Preserve accepted frame order while the decoder is keeping up.
- If the queue overflows, discard the stale queued window and reset the streaming recognizer before accepting the next frame. Do not let sherpa decode audio across a known gap.
- On a wake hit, switch the coordinator to command mode and discard queued post-hit frames so they do not continue through KWS.
- Keep all native inference off the AudioRecord capture thread; keep native release serialized after the worker.
- Surface recoverable inference errors through the audio UI callback without wedging the drain loop.

## Deterministic simulation tests

`WakeWordFrameBufferTest` simulates:
1. 100 ms capture frames with a decoder keeping pace: order is preserved and no frames are dropped.
2. A decoder running at half the capture rate: queue capacity remains bounded, stale backlog is dropped as a single window, and the next frame is marked for recognizer reset.
3. Ownership of PCM arrays so the microphone producer cannot mutate queued samples.
4. Discarding post-wake buffered frames when KWS hands control to command capture.

These are scheduling/queue simulations, not acoustic recognition tests. They do not measure false-accept/false-reject rates, microphone sensitivity, or on-device inference speed.

## Required physical-device acceptance

On the Android 11 Infinix HOT 11S, test in quiet and noisy rooms, at normal speaking distance, screen on/off, and after a sustained listening session. Record successful activations, missed activations, false activations, wake latency, CPU/RAM and temperature. Adjust the queue/threshold only from recorded measurements; do not claim the microphone wake path is production-verified from JVM tests alone.
