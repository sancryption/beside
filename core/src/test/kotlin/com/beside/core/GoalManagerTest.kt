package com.beside.core

import com.beside.core.goals.*
import com.beside.core.evidence.*
import com.beside.core.safety.*
import com.beside.core.world_model.*
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test

/** Explicitly synthetic authorization, unavailable to SessionBoundary and handset code. */
class GoalManagerTest {
    private val token = EvidenceFixtures.token
    private val consent = ConsentContext("synthetic-consent",1)
    private val budget = BudgetPolicy("synthetic-reviewed-10-operations",10,1000)
    private val authorize = object : SyntheticGoalAuthorization {
        override fun permits(spec: GoalSpec, world: WorldSnapshot) =
            spec.token == token && spec.consent == consent && spec.bindings.size == spec.requirements.roles.size &&
                spec.bindings.all { it.problems == listOf(GoalFailure.IDENTITY_UNPROVEN) } &&
                spec.requirements.evidence.filter { it.kind == RequirementKind.CATEGORY_TEXT }.all { requirement ->
                    val id = spec.bindings.single { it.role == requirement.subject }.objectId
                    world.objects.getValue(id).text.any { (it.record.evidence.value as? EvidenceValue.Text)?.text == requirement.expectedText }
                }
    }
    private fun manager() = GoalManager(token,authorize,listOf(budget))
    private fun requirements(family: String = "PACK-A") = GoalCompiler.compile(family).requirements!!
    private fun world(family: String = "PACK-A", count: Int = 0): WorldSnapshot {
        val roles = requirements(family).roles + (0 until count).map { EntityRole("DISTRACTOR $it",RoleKind.ITEM) }
        val objects = linkedMapOf<WorldObjectId,ObjectState>()
        val assessments = linkedMapOf<EvidenceId,WorldPredicateAssessment>()
        roles.forEachIndexed { index,role ->
            val capture = EvidenceFixtures.capture("synthetic-$index")
            val drafts = EvidenceFixtures.normalize(capture).mapIndexed { i,e -> if(i==0) e.copy(
                value=EvidenceValue.Text(role.label)) else e }
            val category = if(role.label.startsWith("CARD A")) "CATEGORY A" else if(role.label.startsWith("CARD B")) "CATEGORY B" else null
            val allDrafts = drafts + if(category != null) listOf(drafts.first().copy(
                id=drafts.first().id.copy(predicate=EvidencePredicate.LABEL_TEXT),value=EvidenceValue.Text(category))) else emptyList()
            val candidates = allDrafts.mapIndexed { i,d ->
                val a = WorldPredicateAssessment(d.id,Applicability.CURRENT,d.value,emptyList(),emptyList(),emptyList(),"synthetic-only")
                assessments[d.id]=a
                SupportedCandidate(EvidenceRecord(d,100,1000,index*2L+i+1,Eligibility.UNKNOWN),a)
            }
            val id=WorldObjectId(EvidenceSession(token),index+1L)
            objects[id]=ObjectState(id,listOf(drafts.first().subject),emptyList(),listOf(candidates.first()),
                candidates.filter { it.record.evidence.id.predicate == EvidencePredicate.LABEL_TEXT },
                candidates[1],candidates[1],TrackVisibility.VISIBLE,TrackLifecycle.CONFIRMED,IdentityStatus.UNVERIFIED,
                emptyList(),allDrafts.map{it.id})
        }
        return WorldSnapshot(1,200,objects.size*2L,objects,emptyList(),assessments,
            WorldDelta(0,1,objects.keys.toList(),assessments.keys.toList()),4096,2048,false,0)
    }
    private fun bindings(w: WorldSnapshot,r: GoalRequirements) = r.roles.associateWith { role ->
        w.objects.values.single { (it.classes.single().record.evidence.value as EvidenceValue.Text).text == role.label }.id }
    private fun validate(m: GoalManager,d: GoalDiagnostic,w:WorldSnapshot, policies:Set<String> = d.requirements!!.policies.toSet(),
        mapping:Map<EntityRole,WorldObjectId> = bindings(w,d.requirements!!)) =
        m.validate(d.ref,w.revision,w,consent,true,policies,mapping)!!

    @Test fun bothFamiliesHaveEveryMandatoryCompletionRequirement() {
        for((family,count) in listOf("PACK-A" to 2,"SORT-B" to 6)) {
            val r=requirements(family)
            assertEquals(count,r.placements.size)
            assertEquals(count*5,r.completion.size)
            assertTrue(r.completion.all{it.destination!=null})
            assertTrue(GoalConstraint.NO_BBOX_CONTAINMENT in r.constraints)
            assertThrows(UnsupportedOperationException::class.java){(r.completion as MutableList).clear()}
            val text=family+": "+r.placements.joinToString("; "){"${it.item.label} -> ${it.destination.label}"}
            assertEquals(r.completion,GoalCompiler.compile(text).requirements!!.completion)
        }
    }
    @Test fun invalidGrammarInventoryMappingsFamiliesAndProhibitedActions() {
        for(text in listOf("", "PACK-A\n", "PACK-A:", "PACK-A:a:b", "PACK-A: -> BOX B"))
            assertNotNull(GoalCompiler.compile(text).failure)
        assertEquals(GoalFailure.UNSUPPORTED,GoalCompiler.compile("NAVIGATE").failure)
        assertEquals(GoalFailure.MISSING_ROLE,GoalCompiler.compile("PACK-A: NOTEBOOK R1 -> BOX B").failure)
        assertEquals(GoalFailure.DUPLICATE_ROLE,GoalCompiler.compile("PACK-A: NOTEBOOK R1 -> BOX B; NOTEBOOK R1 -> BOX B").failure)
        assertEquals(GoalFailure.INVALID_MAPPING,GoalCompiler.compile("PACK-A: NOTEBOOK R1 -> BOX A; POUCH C1 -> BOX B").failure)
        for(category in TaskCategory.entries.filter{it!=TaskCategory.BOUNDED_TABLETOP})
            assertEquals(GoalFailure.PROHIBITED,GoalCompiler.compile("PACK-A",category).failure)
        // Arbitrary predicates and coordinate frames cannot enter this finite grammar.
        for(text in listOf("PACK-A: contains=true", "PACK-A: frame=USER", "SORT-B: NEARER_THAN"))
            assertNotNull(GoalCompiler.compile(text).failure)
    }
    @Test fun syntheticWorkedRunsAndProductionBlock() {
        for(family in listOf("PACK-A","SORT-B")) {
            val w=world(family); val m=manager(); val d=m.receive(family,w)!!
            assertEquals(GoalStatus.AWAITING_CLARIFICATION,d.status)
            assertEquals(d.requirements!!.roles,d.resolution!!.unresolved)
            val validated=validate(m,d,w)
            assertEquals(GoalStatus.VALIDATED,validated.status)
            assertEquals(GoalStatus.ACTIVATED,m.activate(d.ref,w,consent)!!.status)
            assertFalse(validated.spec!!.taskReady); assertFalse(validated.spec.guidanceAuthorized)
            assertFalse(validated.spec.completionVerified)
            val production=GoalManager(token); val p=production.receive(family,w)!!
            assertTrue(GoalFailure.IDENTITY_UNPROVEN in validate(production,p,w).failures)
            assertNull(production.activate(p.ref,w,consent)!!.spec)
            assertTrue(w.objects.values.flatMap{it.classes}.all{it.record.evidence.context==EvidenceContext()})
        }
    }
    @Test fun missingDuplicateAmbiguousConflictingExpiredAndInvalidatedEntities() {
        val w=world(); val original=w.objects.values.first()
        val missing=w.copy(objects=w.objects-original.id)
        assertTrue(EntityResolver.resolve(requirements(),token,missing).unresolved.isNotEmpty())
        val duplicate=original.copy(id=original.id.copy(sequence=99))
        val dup=w.copy(objects=w.objects+(duplicate.id to duplicate))
        val m=manager(); val d=m.receive("PACK-A",dup)!!
        assertTrue(GoalFailure.AMBIGUOUS_IDENTITY in validate(m,d,dup,mapping=bindings(w,requirements())).failures)
        for(state in listOf(Applicability.EXPIRED,Applicability.INVALIDATED,Applicability.CONTRADICTED,Applicability.UNKNOWN,Applicability.STALE)) {
            val bad=original.classes.first().copy(assessment=original.classes.first().assessment.copy(applicability=state,value=null))
            val next=w.copy(objects=w.objects+(original.id to original.copy(classes=listOf(bad))))
            val c=EntityResolver.resolve(requirements(),token,next).candidates.first()
            assertTrue(GoalFailure.EVIDENCE in c.problems)
        }
        val amb=w.copy(objects=w.objects+(original.id to original.copy(identity=IdentityStatus.AMBIGUOUS)))
        assertTrue(GoalFailure.AMBIGUOUS_IDENTITY in EntityResolver.resolve(requirements(),token,amb).candidates.first().problems)
        val lost=w.copy(objects=w.objects+(original.id to original.copy(visibility=TrackVisibility.NOT_VISIBLE)))
        assertTrue(GoalFailure.EVIDENCE in EntityResolver.resolve(requirements(),token,lost).candidates.first().problems)
        assertEquals(3,EntityResolver.resolve(requirements(),token,world(count=128)).candidates.size)
    }
    @Test fun activationRequiresSessionConsentSafetyPolicyBindingsAndWorldRevision() {
        val w=world(); val m=manager(); val d=m.receive("PACK-A",w)!!
        assertTrue(GoalFailure.POLICY in validate(m,d,w,emptySet()).failures)
        assertTrue(GoalFailure.MISSING_ROLE in validate(m,d,w,mapping=emptyMap()).failures)
        val foreign=bindings(w,requirements()).mapValues{it.value.copy(session=EvidenceSession("foreign",9))}
        assertTrue(GoalFailure.SESSION in validate(m,d,w,mapping=foreign).failures)
        val swapped=bindings(w,requirements()).toMutableMap(); val roles=requirements().roles
        swapped[roles[0]]=swapped.getValue(roles[1])
        assertTrue(GoalFailure.MISSING_ROLE in validate(m,d,w,mapping=swapped).failures)
        val bad=m.validate(d.ref,2,w,null,false,emptySet())!!
        assertTrue(bad.failures.containsAll(listOf(GoalFailure.CONSENT,GoalFailure.SAFETY,GoalFailure.WORLD_CHANGED)))
        validate(m,d,w)
        assertEquals(GoalStatus.AWAITING_CLARIFICATION,m.activate(d.ref,w.copy(revision=2),consent)!!.status)
        validate(m,d,w)
        val dependency=w.assessments.keys.first()
        val invalid=w.copy(assessments=w.assessments+(dependency to w.assessments.getValue(dependency).copy(applicability=Applicability.INVALIDATED)))
        assertEquals(GoalStatus.AWAITING_CLARIFICATION,m.activate(d.ref,invalid,consent)!!.status)
    }
    @Test fun clarificationScopesAreFiniteLocalRevocableAndNeverRewriteEvidence() {
        val w=world(); val m=manager(); val d=m.receive("PACK-A",w)!!
        assertEquals(GoalFailure.BUDGET,m.requestScope(d.ref,consent,null,200)!!.failures.single())
        assertEquals(GoalFailure.BUDGET,m.requestScope(d.ref,consent,budget.copy(reference="unreviewed"),200)!!.failures.single())
        val s=m.requestScope(d.ref,consent,budget,200)!!.scope!!
        assertEquals(requirements().roles,s.subjects)
        assertEquals(EvidenceContext(),s.evidenceContext)
        assertTrue(m.scopeApplicable(s,consent,1199,9))
        assertFalse(m.scopeApplicable(s,consent,1200,0))
        assertFalse(m.scopeApplicable(s,consent,200,10))
        assertFalse(m.scopeApplicable(s,consent.copy(revision=2),200,0))
        assertFalse(m.scopeApplicable(s,consent,199,0))
        m.cancel(d.ref); assertFalse(m.scopeApplicable(s,consent,201,0))
        assertNull(m.requestScope(d.ref,consent,budget,201)!!.scope)
    }
    @Test fun modificationSupersessionCancellationPauseResumeDeletionAndLateResults() {
        val w=world(); val m=manager(); val d=m.receive("PACK-A",w)!!
        val foreign=GoalManager(token.copy(processNamespace="another-process")).receive("PACK-A",w)!!
        assertNotEquals(d.ref,foreign.ref)
        validate(m,d,w)
        val modified=m.modify(d.ref,"SORT-B",world("SORT-B"))!!
        assertEquals(d.ref.id,modified.ref.id); assertEquals(d.ref.revision+1,modified.ref.revision)
        assertEquals(GoalStatus.SUPERSEDED,m.predecessor()!!.status)
        assertEquals(modified.ref,m.activate(d.ref,w,consent)!!.ref)
        m.cancel(modified.ref)
        assertEquals(GoalStatus.CANCELLED,m.resolve(modified.ref,w)!!.status)
        val next=m.receive("PACK-A",w)!!; validate(m,next,w)
        m.pause(token.copy(generation=2)); assertNull(m.activate(next.ref,w,consent)!!.spec)
        m.resume(token)
        assertEquals(next.ref,m.receive("SORT-B",w)!!.ref)
        m.resume(token.copy(generation=2))
        assertTrue(GoalFailure.EVIDENCE in validate(m,next,w).failures)
        m.delete(); assertNull(m.diagnostic()); assertNull(m.receive("PACK-A",w))
        assertNull(m.activate(next.ref,w,consent))
    }
    @Test fun serializedSessionOwnerIntegrationAndTermination() {
        val b=SessionBoundary({200},namespace="goal-owner")
        b.start(); b.foreground(true); b.permissions(true); b.enableCamera(true)
        val d=b.submitGoal("PACK-A")!!
        assertEquals(GoalStatus.AWAITING_CLARIFICATION,d.status)
        assertEquals(3,d.clarifications.size)
        b.pause(); assertTrue(GoalFailure.PAUSED in b.goalDiagnostics()!!.failures)
        b.resume(); b.enableCamera(true)
        assertTrue(b.validateGoal(d.ref,0,emptySet(),emptyMap())!!.failures.isNotEmpty())
        b.stop(); assertNull(b.goalDiagnostics()); assertNull(b.submitGoal("PACK-A"))
        b.start(); b.foreground(true); b.enableCamera(true)
        assertNull(b.goalDiagnostics())
        b.cleanupFailed(); assertNull(b.goalDiagnostics())
    }
    @Test fun realCommittedLedgerRemainsUnchangedAndUnresolved() {
        val c=EvidenceFixtures.capture()
        val records=EvidenceFixtures.normalize(c).mapIndexed { i,e -> if(i==0) e.copy(value=EvidenceValue.Text("NOTEBOOK R1")) else e }
        val ledger=EvidenceLedger(EvidenceSession(token))
        assertNull(ledger.admit(token,records,{200}){true}.rejection)
        val before=ledger.committed(210,token)
        val snapshot=SessionWorldModel(EvidenceSession(token)).refresh(ledger,210,token)
        val m=GoalManager(token); val d=m.receive("PACK-A",snapshot)!!
        assertEquals(1,d.resolution!!.candidates.size)
        assertTrue(GoalFailure.EVIDENCE in d.resolution.candidates.single().problems)
        m.modify(d.ref,"SORT-B",snapshot)
        assertEquals(before.records,ledger.committed(210,token).records)
        assertEquals(before.eligibility,ledger.committed(210,token).eligibility)
        assertTrue(ledger.committed(210,token).records.all{it.evidence.context==EvidenceContext()})
    }
    @Test fun categoryEvidenceAndRevalidationCannotBeWaivedByMapping() {
        val w=world("SORT-B"); val m=manager(); val d=m.receive("SORT-B",w)!!
        val card=w.objects.values.first { it.text.isNotEmpty() }
        val missing=w.copy(objects=w.objects+(card.id to card.copy(text=emptyList())))
        assertTrue(GoalFailure.EVIDENCE in validate(m,d,missing).failures)
        validate(m,d,w)
        val category=card.text.single().record.evidence.id
        val expired=w.copy(assessments=w.assessments+(category to w.assessments.getValue(category).copy(applicability=Applicability.EXPIRED)))
        assertEquals(GoalStatus.AWAITING_CLARIFICATION,m.activate(d.ref,expired,consent)!!.status)
        validate(m,d,w); m.activate(d.ref,w,consent)
        m.revalidate(w.copy(revision=2))
        assertEquals(GoalStatus.AWAITING_CLARIFICATION,m.diagnostic()!!.status)
        assertNull(m.diagnostic()!!.spec)
    }
    @Test fun replayAndScalingMeasurements() {
        val compilation=LongArray(300)
        repeat(50){GoalCompiler.compile("PACK-A"); GoalCompiler.compile("SORT-B")}
        repeat(300){val start=System.nanoTime(); GoalCompiler.compile(if(it%2==0)"PACK-A" else "SORT-B"); compilation[it]=System.nanoTime()-start}
        println("GOAL_COMPILATION_NS="+compilation.joinToString(","))
        for(count in listOf(0,32,128,512)) {
            val w=world(count=count); val r=requirements()
            val resolution=LongArray(100); val validation=LongArray(100)
            repeat(100){i ->
                val start=System.nanoTime(); val resolved=EntityResolver.resolve(r,token,w); resolution[i]=System.nanoTime()-start
                assertEquals(3,resolved.candidates.size)
                val m=manager(); val d=m.receive("PACK-A",w)!!
                val t=System.nanoTime(); validate(m,d,w); validation[i]=System.nanoTime()-t
                assertEquals(GoalStatus.ACTIVATED,m.activate(d.ref,w,consent)!!.status)
            }
            println("GOAL_RESOLUTION_${count+3}_NS="+resolution.joinToString(","))
            println("GOAL_VALIDATION_${count+3}_NS="+validation.joinToString(","))
        }
        for(family in listOf("PACK-A","SORT-B")) {
            val w=world(family); val traces=(1..30).map{
                val m=manager(); val d=m.receive(family,w)!!
                val v=validate(m,d,w); val active=m.activate(d.ref,w,consent)!!
                listOf(d.ref,d.status,d.requirements!!.completion,d.resolution!!.candidates,v.status,active.status).toString()
            }
            assertEquals(1,traces.toSet().size)
        }
        println("GOAL_REPLAY=30/30 identical traces per PACK-A/SORT-B; 400/400 synthetic scaling activation runs")
    }
}
