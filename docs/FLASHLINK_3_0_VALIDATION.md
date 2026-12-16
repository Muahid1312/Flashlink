# FlashLink 3.0 RC1 — validation and release gate

Base: tested 2.0 RC1 (9bfeaa8). Work is isolated on feature/flashlink-2.1-performance. Main and the 2.0 branch stay unchanged.

## Implementation
1. TCP buffer requests and negotiated 16 MiB durable checkpoints; retain old protocol framing and mixed-peer 4 MiB behavior.
2. 1 MiB source scan / verified export blocks, preparation timing, no skipped verification or direct-public partial writes.
3. Refined blue/teal interface, category thumbnails, category-wide search and sort, bulk selection with 128-file cap, visible batch summary.
4. Home active transfer entry, history search/filter, low-memory/balanced/fast streaming presets.
5. Home Receive opens a bounded invitation once when the local network is available; manual fallback stays. No background discovery loop or auto-approved peers.
6. Full existing CI plus added tests for mixed checkpoint negotiation, exact checkpoint counts, pause/resume across peer generations, sorting, bulk selection and one-tap receive.

## Physical performance protocol
Compare **2.0 RC1, 3.0 RC1 and Zapya** on the same two phones, same 5 GHz or 2.4 GHz network, same distance and direction, and same non-private 100 MB and 1 GB files. Use 3 or more runs for each app and file; record median wall time from pressing Send to a saved file, median streaming rate, and final verified bytes. For FlashLink record preparation, checkpoint, verification, export, effective socket buffers and interrupted/resumed byte counts from diagnostics. Reverse the phone roles. Record thermal and battery conditions. Do not compare a host loopback timing to a physical Wi-Fi test. If 3.0 is slower than 2.0 or does not approach Zapya on equivalent runs, investigate the measured bottleneck before declaring stable.

## Acceptance gates
- [ ] All Flutter analysis, UI tests, Kotlin/JVM/Android unit tests, metadata/signature checks and preview publication pass.
- [ ] Existing 2.0 storage, APK set sharing, large file, pause/resume and mixed-version real-device tests pass.
- [ ] Median physical wall-clock performance improves vs 2.0 on the same hardware; Zapya parity assessed separately.
- [ ] Confirm home, library, send, receive, history and transfer screens on actual narrow and large-text phones in light and dark modes.
- [ ] No unauthorized transfer, integrity failure or loss of previously saved data.
- [ ] Production signing and release approval before stable publication.

## Remaining constraints
Android scoped storage needs grants for arbitrary documents; default shared folders appear when receiving. Split APK archives require compatible installers. 16 MiB checkpoints trade recovery granularity for fewer fsync/ACK cycles. Larger socket buffers are requests, not guaranteed. Private staging still requires a verified copy into shared storage, and source hashing still reads every byte before offering. Group transfer, cross-platform clients and exact Zapya performance/UI parity are not implemented or verified. No accounts, ads, cloud, analytics, or unnecessary permissions introduced.
