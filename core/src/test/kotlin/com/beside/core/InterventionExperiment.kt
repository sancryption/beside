package com.beside.core

import com.beside.core.intervention.*
import com.beside.core.verification.MissingReason
import org.junit.Test
import java.io.File
import java.util.concurrent.locks.LockSupport

class InterventionExperiment {
    private data class Input(val id: String, val event: InterventionEvent, val at: Long = 200,
        val movement: Boolean = false, val busy: Boolean = false, val deny: Boolean = false)
    private data class Scenario(val id: String, val replay: ProReplay, val inputs: List<List<Input>>)

    private fun scenarios(): List<Scenario> {
        fun single(id: String, preferences: InterventionPreferences = proPreferences, create: (ProReplay) -> Input): Scenario {
            val replay = ProReplay(preferences = preferences)
            return Scenario(id, replay, listOf(listOf(create(replay))))
        }
        val repeats = ProReplay()
        val repeated = repeats.event(InterventionTrigger.TASK_DEVIATION, cause = "same-episode")
        val later = repeats.event(InterventionTrigger.TASK_DEVIATION, cause = "distinct-episode", at = 208,
            dependencies = repeats.newEvidence(208))
        val competing = ProReplay()
        val alternative = competing.otherItem
        val minimum = InterventionPreferences(InterventionFrequency.MINIMAL, proPreferences.modalities, true)
        return listOf(
            single("movement") { Input("move", it.event(InterventionTrigger.TARGET_MOVEMENT), movement = true) },
            single("distractor") { Input("ignore", it.event(InterventionTrigger.TARGET_MOVEMENT, subject = it.otherItem), movement = true) },
            single("wrong-selection") { Input("selection", it.event(InterventionTrigger.WRONG_SELECTION, alternative = it.otherItem)) },
            single("uncertain-selection") { Input("question", it.event(InterventionTrigger.WRONG_SELECTION, supported = false, requirement = it.needs)) },
            single("wrong-destination") { Input("destination", it.event(InterventionTrigger.WRONG_DESTINATION, alternative = it.otherDestination)) },
            single("deviation") { Input("deviation", it.event(InterventionTrigger.TASK_DEVIATION)) },
            single("occlusion") { Input("occluded", it.event(InterventionTrigger.OCCLUSION, requirement = it.needs)) },
            single("missing") { Input("missing", it.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false, requirement = it.needs)) },
            single("earcon") { Input("feedback", it.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false)) },
            single("verifier-unknown") { Input("view", it.ownerEvent()) },
            single("certificate") { Input("revalidate", it.ownerEvent(quality = InterventionEvidence.INVALIDATED_CERTIFICATE)) },
            single("unavailable") { Input("unavailable", it.ownerEvent(missing = setOf(MissingReason.UNAVAILABLE_PRODUCER))) },
            single("low-confidence") { Input("no-positive", it.event(InterventionTrigger.TASK_DEVIATION, dependencies = emptyList())) },
            single("expired") { Input("expired", it.event(InterventionTrigger.TASK_DEVIATION, expiry = it.initialNs)) },
            single("minimal", minimum) { Input("optional", it.event(InterventionTrigger.INSUFFICIENT_EVIDENCE,
                supported = false, requirement = it.needs)) },
            single("active-output") { Input("busy", it.event(InterventionTrigger.TASK_DEVIATION), busy = true) },
            single("deny") { Input("denied", it.event(InterventionTrigger.TASK_DEVIATION), deny = true) },
            Scenario("repeat", repeats, listOf(
                listOf(Input("original", repeated)),
                listOf(Input("same", repeated, 201)),
                listOf(Input("other-source", repeats.event(InterventionTrigger.TASK_DEVIATION, cause = "same-episode",
                    producer = "duplicate-producer"), 202)),
                listOf(Input("cooldown", later, 209)),
                listOf(Input("new", later, 210)),
            )),
            Scenario("competing", competing, listOf(listOf(
                Input("optional", competing.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false)),
                Input("urgent", competing.event(InterventionTrigger.WRONG_SELECTION, alternative = alternative)),
            ))),
        )
    }

    @Test fun collectIfRequested() {
        val dir = System.getenv("BESIDE_PRO_EXPERIMENT")?.let(::File) ?: return
        check(dir.isDirectory)
        File(dir, "events.csv").bufferedWriter().use { output ->
            output.appendLine("fixture,repetition,batch,input,trigger,naive,naive_physical_assertion,policy_modality," +
                "reason,policy_physical_assertion,authorization,evaluation_ns,dependency_ns,repetition_ns,model_event_ns,wall_event_ns")
            repeat(60) { repetition ->
                for (scenario in scenarios()) for ((batch, inputs) in scenario.inputs.withIndex()) {
                    val (id, replay) = scenario
                    val now = inputs.first().at
                    val movement = inputs.singleOrNull { it.movement }?.event
                    val events = if (repetition % 2 == 0) inputs.map { it.event } else inputs.asReversed().map { it.event }
                    val wallStart = System.nanoTime()
                    val decision = replay.evaluate(*events.toTypedArray(), at = now,
                        movement = movement, busy = inputs.any { it.busy })
                    val wallNs = System.nanoTime() - wallStart
                    for (input in inputs) {
                        val event = input.event
                        val physical = event.trigger in setOf(InterventionTrigger.TARGET_MOVEMENT,
                            InterventionTrigger.WRONG_SELECTION, InterventionTrigger.WRONG_DESTINATION, InterventionTrigger.TASK_DEVIATION)
                        val naive = when {
                            input.at >= event.expiresNs -> InterventionModality.SILENT
                            physical -> InterventionModality.SPEAK
                            else -> InterventionModality.ASK
                        }
                        val matched = decision.event === event
                        val candidate = decision.candidate?.takeIf { matched }
                        val authorization = when {
                            candidate == null -> "NONE"
                            input.deny -> {
                                check(replay.policy.transition(candidate, InterventionDelivery.DENIED, now))
                                "DENIED"
                            }
                            else -> {
                                // Feed simulated output history for matched cooldown comparisons.
                                replay.commit(candidate, now)
                                "SIMULATED"
                            }
                        }
                        output.appendLine(listOf(id, repetition, batch, input.id, event.trigger, naive,
                            naive == InterventionModality.SPEAK, if (matched) decision.modality else InterventionModality.SILENT,
                            if (matched) decision.reason else InterventionReason.LOWER_PRIORITY,
                            candidate?.modality == InterventionModality.SPEAK, authorization,
                            if (matched) decision.evaluationNs else "", if (matched) decision.dependencyNs else "",
                            if (matched) decision.repetitionNs else "", if (matched) decision.eventToDecisionNs else "",
                            if (matched) wallNs else "").joinToString(","))
                    }
                }
            }
        }
        File(dir, "bursts.csv").bufferedWriter().use { output ->
            output.appendLine("offered,repetition,policy_evaluation_ns,dependency_ns,repetition_ns,wall_event_ns,reason")
            repeat(160) { repetition ->
                for (offered in listOf(1, 4, 8, 16)) {
                    val replay = ProReplay()
                    val events = Array(offered) { n -> replay.event(InterventionTrigger.TASK_DEVIATION, cause = "episode-$n") }
                    val start = System.nanoTime()
                    val result = replay.evaluate(*events)
                    val wall = System.nanoTime() - start
                    output.appendLine(listOf(offered, repetition, result.evaluationNs, result.dependencyNs,
                        result.repetitionNs, wall, result.reason).joinToString(","))
                }
            }
        }
        File(dir, "session.csv").bufferedWriter().use { output ->
            output.appendLine("repetition,wall_event_ns,policy_evaluation_ns,dependency_ns,repetition_ns,disposition")
            repeat(120) { repetition ->
                // Alternate actual gate grants and denials in separate fresh sessions.
                val session = ProSession(allow = repetition % 2 == 0)
                val event = session.event()
                val start = System.nanoTime()
                val result = session.boundary.evaluateInterventionEvents(listOf(event))!!
                val elapsed = System.nanoTime() - start
                val capability = session.boundary.authorizeIntervention(result.candidate!!)
                val status = if (capability == null) "DENIED" else "AUTHORIZED"
                output.appendLine(listOf(repetition, elapsed, result.evaluationNs, result.dependencyNs,
                    result.repetitionNs, status).joinToString(","))
            }
        }
        File(dir, "rates.csv").bufferedWriter().use { output ->
            output.appendLine("offered_hz,ordinal,arrival_wall_ns,wall_event_ns,evaluation_ns,reason")
            for (rate in listOf(25, 100, 400)) {
                val ordered = List(32) {
                    val replay = ProReplay()
                    replay to replay.event(InterventionTrigger.TASK_DEVIATION)
                }
                val interval = 1_000_000_000L / rate
                val first = System.nanoTime()
                for ((ordinal, fixture) in ordered.withIndex()) {
                    val scheduled = first + ordinal * interval
                    var remaining = scheduled - System.nanoTime()
                    while (remaining > 0) {
                        LockSupport.parkNanos(remaining)
                        remaining = scheduled - System.nanoTime()
                    }
                    val arrival = System.nanoTime()
                    val decision = fixture.first.evaluate(fixture.second)
                    val elapsed = System.nanoTime() - arrival
                    output.appendLine(listOf(rate, ordinal, arrival - first, elapsed, decision.evaluationNs,
                        decision.reason).joinToString(","))
                }
            }
        }
        File(dir, "state.csv").bufferedWriter().use { output ->
            output.appendLine("stored_episodes,repetition,wall_event_ns,evaluation_ns,repetition_ns,reason")
            repeat(48) { repetition ->
                for (size in listOf(0, 8, 24, 48, 64)) {
                    val replay = ProReplay(maxCandidates = 70, maxCauses = 64)
                    repeat(size) { n ->
                        val history = replay.event(InterventionTrigger.TASK_DEVIATION, cause = "history-$n")
                        val old = replay.evaluate(history).candidate!!
                        check(replay.policy.transition(old, InterventionDelivery.DENIED, replay.initialNs))
                    }
                    val event = replay.event(InterventionTrigger.TASK_DEVIATION, cause = "new-episode")
                    val start = System.nanoTime()
                    val decision = replay.evaluate(event)
                    val elapsed = System.nanoTime() - start
                    output.appendLine(listOf(size, repetition, elapsed, decision.evaluationNs, decision.repetitionNs,
                        decision.reason).joinToString(","))
                }
            }
        }
    }
}
