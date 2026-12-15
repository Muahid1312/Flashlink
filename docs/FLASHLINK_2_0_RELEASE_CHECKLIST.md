# FlashLink 2.0.0 RC1 — Release checklist

## Scope
The 2.0 candidate adds direct in-app selection, media/app browsing, persistent authorized folder navigation, categorized public receiving, search, and received-file browsing. The proven TLS identity, certificate pinning, admission protocol, SHA-256, durable checkpoints and transfer engine are retained. Main remains untouched.

## Automated gates
- [ ] Flutter analyze and all widget/controller tests.
- [ ] Native Android/JVM protocol, ledger, ECDSA, APK archive and MediaStore tests.
- [ ] Verify debug APK metadata and signature.
- [ ] Verify test-signed release/AOT preview metadata and signature.
- [ ] Publish APK artifacts only on successful gates.

## Required physical tests — not certified by CI
| ID | Test | Expected result |
|---|---|---|
| D01 | Upgrade both phones; compare pairing codes and send a photo | Encrypted connection, verified bytes |
| D02 | Send video, photo, audio, PDF, ZIP and standalone APK | Save in respective Download/FlashLink folders automatically |
| D03 | Select media across categories; search for an older file | Correct selection/count and category-wide results |
| D04 | Deny, grant, partially grant, then revoke media access | Permission-aware library; no unapproved file access |
| D05 | Grant document subfolder once, reopen app, navigate and select | Persisted grant; no repeated OS picker |
| D06 | Share split application | Complete .apks archive, including base and splits; no auto-install |
| D07 | Receive two files with the same display name | Both retained without overwriting |
| D08 | Cancel/interrupt while exporting | Partial publication safely cleaned or retryable |
| D09 | Pause/resume 100 MB and 1 GB, reverse phone roles | Exact final hash and durable resume |
| D10 | Reopen received file and resend from Received | Readable verified file |
| D11 | Change save folder, restart, restore default | Correct destination; older history accessible |
| D12 | Test narrow phone, large text, light/dark mode | No overflow, clear actions |
| D13 | Android 7–9 fallback | One-time writable SAF folder; no unsupported automatic option |
| D14 | Wrong pairing code, mismatched pin, reject manifest | No application data accepted |

## Constraints
Android 10+ public FlashLink folders appear as files arrive, not at package installation. Android storage rules require a grant for arbitrary documents; no all-files permission. APK sets are bounded and may be reclaimed from the cache. A split set requires a compatible installer and target architecture. No production signing key is configured. No claims of speed or hardware compatibility without measurements. Do not merge to main or mark stable until all release gates and physical tests are verified.
