package com.beside.core

import com.beside.core.evidence.*
import java.lang.ref.Reference
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.ceil

/** Run with :core:test --tests '*EvidenceLedgerExperiment' --rerun-tasks; metrics are in test stdout/XML. */
class EvidenceLedgerExperiment {
    @Test fun boundedSyntheticWorkloads() {
        val token = EvidenceFixtures.token
        val base = EvidenceFixtures.capture()
        val warmupLedger = EvidenceLedger(EvidenceSession(token), 2048)
        repeat(1000) {
            val capture = base.copy(observationId = "warm-$it")
            val drafts = EvidenceFixtures.normalize(capture)
            warmupLedger.admit(token, drafts, { 200 }) { true }
            warmupLedger.observation(capture.observationId)
        }
        warmupLedger.delete()

        for (volume in listOf(128, 1024, 4096)) {
            val normalization = LongArray(volume / 2)
            val admission = LongArray(volume / 2)
            val lookup = LongArray(volume / 2)
            val heapBefore = usedHeap()
            val ledger = EvidenceLedger(EvidenceSession(token), volume)
            for (i in normalization.indices) {
                val capture = base.copy(observationId = "fixture-$i")
                val candidate = EvidenceFixtures.detections(capture)
                val started = System.nanoTime()
                val drafts = EvidenceFixtures.normalize(capture, candidate)
                val normalized = System.nanoTime()
                val result = ledger.admit(token, drafts, { 200 }) { true }
                val committed = System.nanoTime()
                val byId = ledger[drafts.first().id]
                val byObservation = ledger.observation(capture.observationId)
                val bySubject = ledger.subject(drafts.first().subject, EvidencePredicate.CLASS)
                val lookedUp = System.nanoTime()
                normalization[i] = normalized - started
                admission[i] = committed - normalized
                lookup[i] = lookedUp - committed
                assertEquals(2, result.inserted)
                assertEquals(byObservation.first(), byId)
                assertEquals(listOf(byId), bySubject)
            }
            val retainedDelta = usedHeap() - heapBefore
            val existing = EvidenceFixtures.normalize(base.copy(observationId = "fixture-0"))
            val duplicate = ledger.admit(token, existing, { 200 }) { true }
            val conflict = ledger.admit(token, listOf(existing.first().copy(value = EvidenceValue.Text("other"))), { 200 }) { true }
            val overflow = ledger.admit(token, EvidenceFixtures.normalize(base.copy(observationId = "overflow")), { 200 }) { true }
            assertEquals(2, duplicate.duplicates)
            assertEquals(EvidenceRejection.CONFLICTING_ID, conflict.rejection)
            assertEquals(EvidenceRejection.CAPACITY, overflow.rejection)
            assertEquals(volume, ledger.diagnostics().size)
            println("EVI_SYNTHETIC records=$volume batches=${normalization.size} " +
                "normalize_p95_ns=${p95(normalization)} admit_p95_ns=${p95(admission)} " +
                "three_lookups_p95_ns=${p95(lookup)} retained_heap_delta_bytes=$retainedDelta " +
                "duplicates=${duplicate.duplicates} conflicting_id=1 capacity_rejection=1")
            Reference.reachabilityFence(ledger)
        }
    }

    private fun p95(samples: LongArray) = samples.sortedArray()[ceil(samples.size * .95).toInt() - 1]

    private fun usedHeap(): Long {
        repeat(3) { System.gc() }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }
}
