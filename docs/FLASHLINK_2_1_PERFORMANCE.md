# FlashLink 2.1 performance mission

Baseline: verified FlashLink 2.0 RC1 commit 9bfeaa808fd58f53ee35026cd98f7afce832aa8d. User reports slow phone-to-phone transfers; no numeric phone measurements supplied.

## Phase 1: transport and checkpoint overhead
- Request 1 MiB socket send/receive buffers; Android may clamp or ignore requests. Existing diagnostics report effective sizes.
- Both authenticated peers must advertise checkpoint-16m-v1 to use 16 MiB instead of 4 MiB. Mixed versions remain at 4 MiB. Protocol version and frame size remain unchanged.
- Avoid repeated empty EOF checkpoint if the exact offset was already acknowledged.
- Explicit pause still checkpoints at the current boundary; final hash, pinning, TLS, fsync, receiver approval and durable completion remain mandatory.
- Unexpected disconnect may require retransmitting up to roughly 16 MiB plus at most one frame (instead of roughly 4 MiB). This is a deliberate performance/recovery tradeoff, not a claim of faster observed throughput.
- Host pinned-TLS comparison verifies byte equality, actual negotiated interval and checkpoint counts for both fast and mixed configurations. Host timings are not radio benchmarks.

## Next phases
2. Measure source preparation and destination export separately; optimize only where measurements support it.
3. Real two-phone benchmark: same file, phones, direction, distance, Wi-Fi band and network; compare 2.0 with 2.1 over at least three trials each. Include full wall-clock duration, streaming speed, final saving, pause/resume and hash verification.
4. Optimize further if needed and release only after full CI and physical regression validation.

No real-device throughput improvement has yet been measured. Do not promise a speed multiplier. Preserve 2.0 and main.
