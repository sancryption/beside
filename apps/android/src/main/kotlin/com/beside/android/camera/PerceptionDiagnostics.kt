package com.beside.android.camera

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.beside.android.BuildConfig
import com.beside.core.detection.ImageBox
import com.beside.core.evidence.EvidenceId
import com.beside.core.evidence.EvidenceValue
import com.beside.core.ocr.OcrResult
import com.beside.core.spatial.SpatialResult
import com.beside.core.tasks.description
import com.beside.core.tracking.TrackingInputs
import com.beside.core.tracking.TrackingResult
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun PerceptionDiagnostics(camera: SessionCamera, live: Boolean, state: String, revision: Int,
    onEnd: () -> Unit, onClose: () -> Unit) {
    var selected by remember { mutableStateOf(camera.selectedModel) }
    var actionRevision by remember { mutableIntStateOf(0) }
    var goalText by remember { mutableStateOf("PACK-A") }
    LaunchedEffect(live) {
        while (live) {
            delay(250)
            actionRevision++
        }
    }
    val pipeline = camera.perception
    val snapshot = remember(revision, actionRevision, pipeline) {
        val latest = pipeline?.latest?.takeIf {
            SystemClock.elapsedRealtimeNanos() < it.detections.observation.deadlineNs
        }
        val text = pipeline?.ocrStatusNow()
        Triple(latest, pipeline?.ocr, text)
    }
    val (update, ocr, ocrStatus) = snapshot
    val ledger = camera.evidenceDiagnostics()
    val world = camera.worldSnapshot()
    val goal = camera.goalDiagnostics()
    val batch = update?.detections
    val trackUpdate = update?.tracking as? TrackingResult.Candidates
    val quality = camera.qualityDiagnostic
    val capture = camera.diagnostic
    val duration = if (capture == null) 0.0 else (capture.receivedElapsedNs - camera.firstReceivedNs) / 1e9
    fun rate(count: Long) = if (duration > 0) String.format(Locale.ROOT, "%.1f Hz", count / duration) else "—"
    fun ms(ns: Long?) = ns?.let { String.format(Locale.ROOT, "%.1f ms", it / 1e6) } ?: "—"
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .85f)
                .padding(16.dp).testTag("perceptionDiagnostics")) {
                Text("Development diagnostics", style = MaterialTheme.typography.titleLarge)
                Text("Experimental perception · $state")
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // This is a development inspection route; no physical instruction or speech dispatch.
                Text("GOAL-001 · bounded intent", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(value = goalText, onValueChange = { if(it.length <= 512) goalText=it },
                    label = { Text("PACK-A or SORT-B") }, singleLine = true)
                Row {
                    TextButton(enabled=live,onClick={camera.submitGoal(goalText); actionRevision++}) { Text("Compile goal") }
                    TextButton(enabled=goal!=null,onClick={camera.cancelGoal(); actionRevision++}) { Text("Cancel goal") }
                }
                TextButton(enabled=live && goal!=null,onClick={camera.checkGoalBlockers(); actionRevision++}) { Text("Check activation blockers") }
                goal?.let { g ->
                    Text("${g.ref.id} revision ${g.ref.revision} · ${g.status} · ${g.requirements?.family ?: "unsupported"}")
                    Text("Failures ${g.failures.joinToString().ifEmpty { "none" }}")
                    Text("Activation ${g.status == com.beside.core.goals.GoalStatus.ACTIVATED} · production identity/freshness unresolved")
                    g.requirements?.let { r ->
                        Text("Roles ${r.roles.joinToString { it.label }}")
                        Text("Evidence ${r.evidence.joinToString { "${it.subject.label}: ${it.kind}" }}")
                        Text("Completion ${r.completion.joinToString { "${it.subject.label}: ${it.kind}" }}")
                    }
                    g.resolution?.candidates?.forEach { Text("Candidate ${it.role.label} → #${it.objectId.sequence} · ${it.problems}") }
                    Text("Resolved ${g.spec?.bindings?.size ?: 0} · unresolved ${g.resolution?.unresolved?.joinToString { it.label }}")
                    Text("Clarifications ${g.clarifications} · acquisition ${g.scope?.purpose ?: "none; budget policy unresolved"}")
                    g.scope?.let { Text("${it.token} · consent ${it.consent} · ${it.issuedNs}..${it.expiresNs} ns · ${it.budget}" +
                        " · ${it.subjects} · ${it.predicates} · ${it.operations} · cancels ${it.cancellation}") }
                    camera.goalPredecessor()?.let { Text("Previous ${it.ref} · ${it.status}") }
                }
                    Text("VER-001 · physical verification", style = MaterialTheme.typography.titleSmall)
                    Text("Native boxes, OCR and tracking are candidates. Physical cue extraction unavailable; production verification blocked.")
                    camera.verificationDiagnostics()?.let { verification ->
                        Text("${verification.outcome} · evaluated ${verification.evaluatedNs} ns · ${verification.latencyNs} ns evaluation")
                        verification.request?.let { request ->
                            Text("${request.context} · ${request.step.postcondition} · delivery ${request.delivery}")
                        }
                        verification.audit?.let { Text("Final audit · ${it.mandatory.size} mandatory requirements · barrier ${it.after}") }
                        verification.observations.forEach { Text("Observation ${it.observationId} · captured ${it.captureNs} · ${it.captureClockDomain}") }
                        verification.cues.forEach { Text("${it.origin} · ${it.kind} · ${it.producer} · from ${it.fromObservation} · resolves ${it.resolves} · dependencies ${it.dependencies}") }
                        verification.unresolved.forEach { Text("Reacquisition · ${it.kind} · ${it.reason}") }
                        verification.certificate?.let { Text("Certificate world r${it.worldRevision} · expiry ${it.expiresNs} · ${it.dependencies}") }
                    }
                    Text("TSK-001 · task engine", style = MaterialTheme.typography.titleSmall)
                    Text("PRO-001 · intervention diagnostics", style = MaterialTheme.typography.titleSmall)
                    val intervention = camera.interventionDiagnostics()
                    if (intervention == null) Text("Production intervention policy unavailable.")
                    else {
                        Text("Synthetic evaluation · ${intervention.policy} · ${intervention.origin}")
                        Text("${intervention.trigger} · cause ${intervention.cause} · producer ${intervention.producer}")
                        Text("${intervention.context?.goal} · ${intervention.context?.task} · entity ${intervention.affectedEntity?.sequence}")
                        Text("Evidence eligible ${intervention.evidenceEligible} · goal relevant ${intervention.relevant} · ${intervention.evidenceQuality}")
                        Text("Predicates ${intervention.affectedPredicates} · evidence ${intervention.evidenceApplicability} · unresolved ${intervention.missing}")
                        intervention.evidence.take(16).forEach { Text(it.description()) }
                        intervention.terms?.let {
                            Text("Utility ${it.expectedUtility} · relevance ${it.goalRelevance} · evidence ${it.evidenceQuality} · urgency ${it.urgency}")
                            Text("Interruption cost ${it.interruptionCost} · repetition cost ${it.repetitionCost} · score ${it.score}")
                        }
                        Text("Frequency ${intervention.frequency} · another view ${intervention.allowsAnotherView}")
                        Text("${intervention.modality} · ${intervention.reason} · cooldown through ${intervention.cooldownUntilNs ?: "—"} ns")
                        Text("Authorization and delivery ${intervention.delivery ?: "—"} · cancellation ${intervention.cancellation ?: "—"}")
                        Text("Evaluation ${ms(intervention.evaluationNs)} · event to decision ${ms(intervention.eventToDecisionNs)}")
                    }
                    camera.taskDiagnostics()?.let { task ->
                        Text("${task.family ?: goal?.requirements?.family ?: "No task family"} · ${task.state} · ${task.decision}")
                        Text(if (task.synthetic) "Synthetic execution" else "Production execution blocked by identity, freshness and operational policy")
                        task.task?.let { ctx ->
                            Text("${ctx.task.id} r${ctx.task.revision} · goal r${ctx.goal.revision}" +
                                " · step ${ctx.step.ordinal}/${task.totalSteps} · attempt ${ctx.attempt}")
                        }
                        task.step?.let { Text("Preconditions ${it.preconditions.joinToString()}") }
                        task.requirements.forEach { Text("${it.requirement.role.label} ${it.requirement.need} · ${it.deficiency}") }
                        task.acquisition?.let { Text("Scheduler request ${it.sequence} · ${it.requirements.size} requirements") }
                        task.candidate?.let { Text("Candidate · ${it.description()}") }
                        Text("Delivery ${task.delivery} · verification ${if (task.verification != null) "requested" else "idle"}")
                        Text("Step certificates ${task.verifiedSteps}/${task.totalSteps} · final audit ${if (task.audit != null) "pending" else task.state}")
                        task.failure?.let { Text("Blocker or recovery · $it") }
                        if (task.remaining.isNotEmpty()) Text("Remaining experimental budgets ${task.remaining}")
                    }
                    if (live) {
                        DisposableEffect(camera) { onDispose { camera.showPreview(null) } }
                        AndroidView(factory = { context -> PreviewView(context).also {
                            it.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            it.scaleType = PreviewView.ScaleType.FIT_CENTER
                            it.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            camera.showPreview(it)
                        } }, modifier = Modifier.fillMaxWidth().height(130.dp).clipToBounds())
                    }
                    world?.let { w ->
                        Text("World revision ${w.revision}", Modifier.testTag("worldRevision"), style = MaterialTheme.typography.titleSmall)
                        Text("${w.objects.size}/${w.objectCapacity} objects; ${w.relations.size}/${w.relationCapacity} relations; update ${ms(w.updateLatencyNs)}; full ${w.capacityExhausted}")
                        for (obj in w.objects.values.take(16)) {
                            Text("Object ${obj.id.sequence}: ${obj.lifecycle}, ${obj.visibility}, ${obj.identity}")
                            Text("Candidates ${obj.candidates.joinToString { it.localId }}; tracks ${obj.tracks.joinToString { it.sequence.toString() }}")
                            Text("Classes " + obj.classes.joinToString { (it.record.evidence.value as? EvidenceValue.Text)?.text ?: "unknown" })
                            Text("Text " + obj.text.joinToString { (it.record.evidence.value as? EvidenceValue.Text)?.text ?: "unreadable" })
                            Text("Current ${obj.currentGeometry?.record?.evidence?.value ?: "unknown"}; last seen ${obj.lastSeenGeometry?.record?.evidence?.value ?: "unknown"}")
                            Text("Uncertainty ${obj.uncertainty.joinToString()}; evidence ${obj.evidence.joinToString { it.description() }}")
                            Text("Geometry expires ${obj.lastSeenGeometry?.record?.expiresElapsedNs ?: 0} ns")
                        }
                        for (r in w.relations.take(16)) Text("${r.subject.sequence} to ${r.reference.sequence}: ${r.candidate.record.evidence.value}; ${r.candidate.assessment.applicability}")
                        for (a in w.assessments.values.toList().takeLast(16)) Text("${a.evidenceId.description()}: ${a.applicability}; ${a.reasons.joinToString()}; conflicts ${a.contradictions.joinToString { it.description() }}")
                        Text("Showing up to 16 objects, relations and recent assessments. Policy unresolved; no guidance.")
                    }
                    Text("Model and resources", style = MaterialTheme.typography.titleSmall)
                    Text("${pipeline?.model?.id ?: selected.id} · ONNX Runtime CPU · ${pipeline?.modelStatus ?: "idle"}")
                    if (pipeline == null) {
                        val models = DetectorModel.entries.filter {
                            it != DetectorModel.YOLOE_EXPANDED || BuildConfig.USE_EXPANDED_YOLOE
                        }
                        for (model in models) TextButton(onClick = {
                            camera.selectedModel = model
                            selected = model
                        }) { Text(if (selected == model) "${model.id} selected" else "Use ${model.id}") }
                    }
                    if (pipeline != null) {
                        Text("Camera delivered ${capture?.observationSequence ?: 0} · ${rate((capture?.observationSequence ?: 1)-1)}")
                        Text("Quality ${camera.qualitySamples} · ${rate((camera.qualitySamples-1).coerceAtLeast(0))}" +
                            " · evaluation ${ms(quality?.evaluationDurationNs)}")
                        Text("Perception ${pipeline.completed} · ${rate(pipeline.completed)} · busy skips ${pipeline.busySkipped}" +
                            " · quality skips ${pipeline.qualitySkipped} · rejected ${pipeline.rejected}")
                        Text("Detector worker ${if (pipeline.workerOccupied) "occupied" else "idle"}" +
                            " · load ${ms(pipeline.modelLoadNs)} · camera producer drops unavailable")
                        pipeline.failure?.let { Text("Latest rejection $it") }
                        quality?.assessment?.let {
                            Text("Quality ${it.decision} · ${it.findings.joinToString().ifEmpty { "no findings" }}")
                            it.metrics?.let { m -> Text(String.format(Locale.ROOT,
                                "Mean luma %.1f · dark %.1f%% · bright %.1f%% · detail %.1f",
                                m.meanLuma, m.darkFraction * 100, m.brightFraction * 100, m.detailVariance)) }
                        }
                        Text("Occlusion, framing and evidence sufficiency unknown.")
                        Text("Observation ${batch?.observation?.observationId ?: capture?.observationId ?: "waiting"}")
                        if (update != null && batch != null) {
                            Text("Preprocess ${ms(update.preprocessNs)} · ${if (update.coldInference) "cold" else "warm"} " +
                                "inference ${ms(update.inferenceNs)} · decode ${ms(update.decodeNs)} · track ${ms(update.trackerNs)}" +
                                " · spatial ${ms(update.spatialNs)}" +
                                " · receipt to spatial update ${ms(update.endToEndNs + update.spatialNs)}")
                            Text("Analysis map · unrotated source", style = MaterialTheme.typography.titleSmall)
                            val roi = ocr?.request?.takeIf { it.observation.observationId == batch.observation.observationId }
                            CandidateMap(batch.detections.map { it.box }, roi?.let {
                                ImageBox(it.roi.left.toDouble() / it.sourceWidth, it.roi.top.toDouble() / it.sourceHeight,
                                    it.roi.right.toDouble() / it.sourceWidth, it.roi.bottom.toDouble() / it.sourceHeight)
                            }, batch.mapping.sourceWidth.toFloat() / batch.mapping.sourceHeight)
                            Text("${batch.detections.size} detection candidates · camera continuity unknown")
                            for (candidate in batch.detections) {
                                val id = TrackingInputs.candidateId(candidate)
                                val track = trackUpdate?.tracks?.firstOrNull { it.supports.lastOrNull()?.let { link ->
                                    link.observationId == batch.observation.observationId && link.candidateId == id
                                } == true }
                                Text("${pipeline.model?.classNames?.getOrNull(candidate.classIndex)} · $id · raw ${String.format(Locale.ROOT, "%.3f", candidate.scoreRaw)}" +
                                    (track?.let { " · #${it.id.sequence} ${it.lifecycle}" } ?: ""))
                            }
                            trackUpdate?.tracks?.forEach { Text("#${it.id.sequence} ${it.lifecycle} · ${it.uncertainty.joinToString()}") }
                            Text("Spatial · captured IMAGE", style = MaterialTheme.typography.titleSmall)
                            when (val spatial = update.spatial) {
                                is SpatialResult.Rejected -> Text("Spatial unavailable · ${spatial.reason}")
                                is SpatialResult.Candidates -> {
                                    Text("TABLE ${spatial.tableAvailability} · ${spatial.pairs.size} captured pairs")
                                    for (pair in spatial.pairs.take(12)) {
                                        val subject = pair.subject.detection.candidateId
                                        val reference = pair.reference.detection.candidateId
                                        Text("$subject → $reference · " +
                                            pair.image.relations.joinToString().ifEmpty { "geometry unknown" })
                                        Text(pair.image.uncertainty.joinToString())
                                    }
                                    if (spatial.pairs.size > 12) Text("Showing the first 12 pairs")
                                }
                            }
                        }
                        pipeline.schedulerDiagnostics()?.let { scheduler ->
                            Text("SCH-001 · ${scheduler.blocker ?: "eligible"}", style = MaterialTheme.typography.titleSmall)
                            Text("Development perception · production scheduling policy unresolved")
                            Text("Context ${scheduler.context} · policy ${scheduler.policy}")
                            Text("Jobs ${scheduler.jobs.size} · reserved ${scheduler.reserved} · consumed ${scheduler.consumed}")
                            Text("Dispatch ${scheduler.dispatched} · attempts ${scheduler.attempts} · completed ${scheduler.completed}")
                            Text("Cancelled ${scheduler.cancelled} · expired ${scheduler.expired} · ${scheduler.latencyNs} ns")
                            scheduler.decisions.forEach { Text("${it.requirement.need}: ${it.deficiency} · ${it.operation} · ${it.blocker} · utility ${it.utility}") }
                            scheduler.jobs.forEach { Text("#${it.job.id} ${it.state} · deadline ${it.job.deadlineNs} · native reader ${it.nativeReading}") }
                        }
                        Text("On-demand OCR · $ocrStatus", style = MaterialTheme.typography.titleSmall)
                        if (live) {
                            TextButton(onClick = { pipeline.requestOcr(OcrSelection.CENTER); actionRevision++ }) {
                                Text("Read center of next sample")
                    }
                    if (ledger != null) {
                        Text("Evidence history · ${ledger.size} of ${ledger.capacity}", Modifier.testTag("evidenceHistory"),
                            style = MaterialTheme.typography.titleSmall)
                        Text("Last admission ${ms(ledger.lastAdmissionNs)} · Rejections " +
                            ledger.rejected.entries.joinToString { "${it.key} ${it.value}" }.ifEmpty { "none" })
                        for (record in ledger.recent) {
                            val e = record.evidence
                            val value = (e.value as? EvidenceValue.Text)?.text ?: e.value?.toString() ?: "unknown"
                            Text("#${record.commitSequence} · ${e.id.description()} · $value")
                            Text("${e.source.provider} · ${e.epistemicStatus} · Admission ${record.admittedElapsedNs} ns" +
                                " · Expiry ${record.expiresElapsedNs} ns · ${record.freshnessAtAdmission}")
                            e.detail?.let { Text(it.toString()) }
                            if (e.supports.isNotEmpty()) Text("Supports ${e.supports.joinToString { it.description() }}")
                            if (e.contradicts.isNotEmpty()) Text("Contradicts ${e.contradicts.joinToString { it.description() }}")
                        }
                    }
                            TextButton(onClick = { pipeline.requestOcr(OcrSelection.TOP_DETECTION); actionRevision++ }) {
                                Text("Read top detection on next sample")
                            }
                        }
                        if (ocr != null) {
                            val r = ocr.request.roi
                            Text("ROI ${r.left}, ${r.top} to ${r.right}, ${r.bottom} · ${ms(ocr.elapsedNs)}")
                            Text("OCR observation ${ocr.request.observation.observationId}")
                            if (ocr.result is OcrResult.Candidates) {
                                val lines = ocr.result.lines
                                if (lines.isEmpty()) Text("No text returned")
                                for (line in lines) Text("${line.text} · ${line.uncertainty.joinToString()}")
                                val linked = lines.filter { it.candidateObjectIds.size == 1 }
                                    .groupBy { it.candidateObjectIds.single() }
                                if (linked.values.any { linesForObject -> linesForObject.map { it.text.trim() }.distinct().size > 1 })
                                    Text("Multiple distinct lines for at least one candidate. Label remains uncertain.")
                            }
                        }
                    } else Text("Start a session and allow local camera capture to run perception.")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onClose) { Text("Close") }
                    if (state != "INACTIVE") TextButton(onClick = onEnd) { Text("End session") }
                }
            }
        }
    }
}

private fun EvidenceId.description() = "$observationId / $producer / $producerKey / $predicate"

@Composable
private fun CandidateMap(detections: List<ImageBox>, roi: ImageBox?, ratio: Float) {
    Canvas(Modifier.fillMaxWidth().height(105.dp).background(Color(0xFF242924)).testTag("analysisCandidateMap")) {
        val width = minOf(size.width, size.height * ratio)
        val height = width / ratio
        val left = (size.width - width) / 2
        val top = (size.height - height) / 2
        fun box(b: ImageBox, color: Color) = drawRect(color,
            Offset(left + (b.left * width).toFloat(), top + (b.top * height).toFloat()),
            Size(((b.right - b.left) * width).toFloat(), ((b.bottom - b.top) * height).toFloat()), style = Stroke(2.dp.toPx()))
        box(ImageBox(0.0, 0.0, 1.0, 1.0), Color.Gray)
        detections.forEach { box(it, Color(0xFFB4DDBC)) }
        roi?.let { box(it, Color(0xFFFFCF77)) }
    }
}
