# Initial risk register

Status: inherited engineering concerns, not a completed hazard analysis. Owners are unassigned; formal policies and severity scales remain ARC-001 work. No mitigation is claimed implemented.

| Risk | Planned control / evidence | Blocking gate |
| --- | --- | --- |
| Similar targets or missed objects | Controlled tasks, OCR disambiguation, fixed recall/identity benchmarks | DET/TRK/VER |
| ID switch, occlusion, off-camera swap | Bounded identity, uncertain state, reacquisition | TRK/WM/VER |
| Poor framing or stale spatial advice | Quality coaching, freshness invalidation, new evidence | QLT/WM/SCH |
| False verification from correlated evidence | Observable postconditions and diversity policy, false-success fixtures | ARC-001/VER |
| Excessive or missed intervention | Relevance, cooldown, deduplication, preferences and replay metrics | PRO |
| VLM hallucination or late answer | Advisory candidates only, validation and supersession/TTL | SAF/CLD |
| Network or thermal/resource loss | Local core, adaptive workload, explicit abstention | CAM/INT |
| Accessibility regression | TalkBack core flow and appropriate BLV review | FE/AUD/INT |
| Privacy breach or confidential source publication | Consent, minimal retention, encrypted state design, repository scan and human review | ARC-001/PR review |
| Licensing incompatibility | Separate exact dependency/weights/dataset/SDK review | Adoption/distribution |
| Novelty overclaim or demo overfit | Claim ledger, matched baselines, randomized disturbances, negative results | EVAL/DEMO |
| Schedule compression | Cut optional cloud before core mechanisms | Scope review |
