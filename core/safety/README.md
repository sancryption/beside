# Safety and communication authorization

Status: foundational SAF-001 capture-shell implementation IN_PROGRESS under the owner's partial release; ARC-001 remains open.

Responsibility: Own prohibited-task and final communication authorization boundaries.

Boundary: No upstream component may bypass the gate; policy tests are not real-world safety proof.

Package: `com.beside.core.safety`. `SessionBoundary` implements explicit capture admission, cancellation generation, foreground/permission/consent checks, bounded experimental policy and a closed control-message vocabulary. All typed task categories fail closed; there is no natural-language goal execution or physical instruction route. This is not the downstream evidence-based CommunicationGate implementation. Host unit tests exercise admission, expiry, revocation, cleanup faults and late results; device acceptance remains pending.
