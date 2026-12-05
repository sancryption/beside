package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.world_model.*
import com.beside.core.spatial.*
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ceil

/** Deterministic synthetic workload; elapsed measurements describe this JVM only. */
class WorldModelExperiment {
    @Test fun measureUpdateLookupRelationsInvalidationAndReplay() {
        val token=EvidenceFixtures.token
        val session=EvidenceSession(token)
        repeat(100) {
            val l=EvidenceLedger(session); val c=EvidenceFixtures.capture("warm-$it")
            l.admit(token,EvidenceFixtures.normalize(c),{200}){true}
            SessionWorldModel(session).refresh(l,200,token)
        }
        for(volume in listOf(16,64,128,256)) {
            val before=heap(); val ledger=EvidenceLedger(session); val world=SessionWorldModel(session)
            val update=mutableListOf<Long>(); val lookup=mutableListOf<Long>(); val relations=mutableListOf<Long>()
            for(i in 0 until volume) {
                val c=EvidenceFixtures.capture("sequence-$i",100+i.toLong()*10)
                val d=EvidenceFixtures.detections(c,100000,true)
                assertNull(ledger.admit(token,EvidenceFixtures.normalize(c,d),{c.receivedElapsedNs+2}){true}.rejection)
                var start=System.nanoTime(); val s=world.refresh(ledger,c.receivedElapsedNs+3,token); update.add(System.nanoTime()-start)
                val lookupId=s.objects.keys.last()
                start=System.nanoTime(); assertNotNull(world.objectById(lookupId)); lookup.add(System.nanoTime()-start)
                val spatial=SpatialProcessor({c.receivedElapsedNs+4}){true}.evaluate(d,TrackingResult.Rejected(TrackingFailure.INVALID_INPUT),d.observation) as SpatialResult.Candidates
                val records=(EvidenceNormalizer.image(c,d,spatial,null) as NormalizedEvidence.Batch).records
                assertNull(ledger.admit(token,records,{c.receivedElapsedNs+5}){true}.rejection)
                start=System.nanoTime(); world.refresh(ledger,c.receivedElapsedNs+6,token); relations.add(System.nanoTime()-start)
            }
            val now=10000L
            val final=world.refresh(ledger,now,token)
            val replay=SessionWorldModel(session).refresh(ledger,now,token)
            assertEquals(final.objects,replay.objects); assertEquals(final.relations,replay.relations)
            assertEquals(final.assessments,replay.assessments)
            val retained=heap()-before
            val invalidation=mutableListOf<Long>()
            repeat(30) {
                val start=System.nanoTime(); world.invalidateGeometry(InvalidationReason.CAMERA_MOVED)
                world.refresh(ledger,now,token); invalidation.add(System.nanoTime()-start)
            }
            fun metrics(label:String,values:List<Long>):String {
                val a=values.sorted(); return "$label p50_ns=${a[ceil(a.size*.5).toInt()-1]} p95_ns=${a[ceil(a.size*.95).toInt()-1]} max_ns=${a.last()}"
            }
            println("WM_SYNTHETIC observations=$volume objects=${final.objects.size} relations=${final.relations.size} records=${ledger.diagnostics().size} heap_delta_bytes=$retained replay_equal=true")
            println(metrics("update",update)); println(metrics("lookup",lookup)); println(metrics("relation_update",relations)); println(metrics("invalidation",invalidation))
            java.lang.ref.Reference.reachabilityFence(world)
        }
    }
    private fun heap():Long { repeat(3){System.gc()}; return Runtime.getRuntime().let{it.totalMemory()-it.freeMemory()} }
}
