# Task orchestration

TSK-001 implements a deterministic task engine for the PACK-A and SORT-B synthetic fixtures. SessionBoundary owns serialization and hard fences, and TaskEngine owns step and task progress. See [TSK-001](../../docs/tsk-001.md) for the graph, transition guards, evidence and scheduler contracts, and pending production work.
