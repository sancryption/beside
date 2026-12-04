# Session tracking

TRK-001 IN_PROGRESS. `SessionCandidateTracker` implements bounded, capture-ordered high/low-score association, motion prediction, one-to-one global assignment, ambiguity splitting and TENTATIVE/CONFIRMED/LOST/EXPIRED candidates. No track ID proves physical identity. A missed observation breaks continuity conservatively; reappearance gets a new ID. Evidence-linked reassociation is an explicit unverified link and never merges histories. See [implementation and pending acceptance](../../docs/trk-001.md).

Responsibility: Associate detections and maintain bounded short-term session continuity.

Boundary: No long-term re-identification; identity thresholds remain uncalibrated.

No Android/model dependencies, media, logging, world-state writes or user communication. `TrackingInputs` accepts existing detector/OCR candidates with exact capture provenance. Policies are explicitly experimental, not calibrated.
