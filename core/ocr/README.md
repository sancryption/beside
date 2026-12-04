# Selective OCR

Status: OCR-001 IN_PROGRESS; ARC-001 ACTIVE. Real bundled ML Kit recognition lives at the Android boundary; core owns candidate mapping, bounded ROI conversion and job fencing.

Responsibility: Adapt on-device ROI text observations for unresolved goal predicates.

Boundary: recognized text and geometric associations never prove physical identity or mutate authoritative world state. See [implementation/validation](../../docs/ocr-001.md).

Package: `com.beside.core.ocr`. Host tests cover normal/ambiguous/invalid/stale/cancellation cases. Actual SDK instrumentation and handset accuracy/performance remain pending.
