package com.beside.core.safety

import com.beside.core.evidence.*
import com.beside.core.ocr.OcrUncertainty
import com.beside.core.world_model.*
import java.util.Locale

internal enum class VisualIntent { SCENE, READ, FIND, RELATION, PACK, SORT, ORGANIZE, NEXT, CHECK, REPEAT, PAUSE }
internal data class VisualRequestIntent(val kind: VisualIntent, val subject: String? = null,
    val reference: String? = null)

private val location = Regex("^(?:where (?:is|are)|(?:can|could|would) you (?:find|locate)|find|locate) (.+)$")
private val relationship = Regex("^(?:is|are) (.+?) (?:to the (?:left|right) of|above|below|next to|near) (.+)$")
private val unsupported = setOf("not", "never", "don't", "dont", "didn't", "didnt", "without", "road",
    "cross", "traffic", "medication", "dose", "drive", "payment", "emergency", "burning", "hazardous")
private val prefixes = Regex("^(?:(?:can|could|would) you |please )+")
private val articles = Regex("^(?:the|my|a|an|some) +")
private val pronouns = setOf("it", "that", "this", "one", "that one", "this one", "them")

internal fun interpretVisualSpeech(alternatives: List<String>): VisualRequestIntent? {
    if (alternatives.size !in 1..3 || alternatives.any { it.length !in 1..128 }) return null
    return alternatives.map(::visualIntent).distinct().singleOrNull()
}

private fun visualIntent(phrase: String): VisualRequestIntent? {
    val text = phrase.lowercase(Locale.ROOT).replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}' ]"), " ").trim().replace(Regex(" +"), " ")
        .removeSuffix(" please").replaceFirst(prefixes, "")
    val words = text.split(' ').toSet()
    fun has(vararg options: String) = options.any(words::contains)
    fun intent(kind: VisualIntent) = VisualRequestIntent(kind)
    fun entity(value: String) = value.replaceFirst(articles, "").takeIf {
        it.length in 1..36 && it.split(' ').size <= 4 && " and " !in it && " or " !in it
    }?.let { if (it in pronouns) "it" else it }
    if (text in setOf("i didn't understand", "i did not understand", "i didn't catch that"))
        return intent(VisualIntent.REPEAT)
    if (words.any(unsupported::contains)) return null
    if (Regex("^(stop|pause|hold on|wait) (?:for )?(?:a |one )?(moment|second|bit)$").matches(text))
        return intent(VisualIntent.PAUSE)
    if (has("stop", "pause", "cancel", "resume", "and", "then", "or")) return null
    relationship.matchEntire(text)?.let {
        val subject = entity(it.groupValues[1]) ?: return null
        val reference = entity(it.groupValues[2]) ?: return null
        return VisualRequestIntent(VisualIntent.RELATION, subject, reference)
    }
    location.matchEntire(text)?.let {
        return VisualRequestIntent(VisualIntent.FIND, entity(it.groupValues[1]) ?: return null)
    }
    if (has("again") && has("explain", "say", "tell", "repeat")) return intent(VisualIntent.REPEAT)
    val options = buildList {
        if ((has("read", "reading") && has("this", "that", "it", "text", "label", "words", "sign", "writing")) ||
            (has("say", "says", "written") && has("what") && has("this", "that", "it", "label", "sign")))
            add(VisualIntent.READ)
        if ((has("see", "visible", "around", "ahead", "front") && has("what", "describe", "show")) ||
            (has("describe") && has("scene", "surroundings", "view", "camera")))
            add(VisualIntent.SCENE)
        if (has("pack", "packing") && (words.size == 1 || has("help", "start", "task", "these", "things", "items", "them")))
            add(VisualIntent.PACK)
        if (has("sort", "sorting") && (words.size == 1 || has("help", "start", "task", "these", "things", "objects", "them")))
            add(VisualIntent.SORT)
        if (has("organize", "organise", "arrange") && has("help", "these", "things", "objects"))
            add(VisualIntent.ORGANIZE)
        if (has("next") && has("do", "step", "what")) add(VisualIntent.NEXT)
        if (has("right", "correct", "correctly", "verify", "check") &&
            has("put", "place", "placed", "placement", "box", "tray")) add(VisualIntent.CHECK)
    }
    return options.singleOrNull()?.let(::intent)
}

internal object VisualAnswerFreshness : FreshnessPolicy {
    override val reference = "INT-001 descriptive observations"
    override val frameLocalDescriptions = true
    override fun assess(record: EvidenceRecord, atElapsedNs: Long): Applicability =
        if (atElapsedNs in record.evidence.capture.receivedElapsedNs until record.expiresElapsedNs)
            Applicability.CURRENT else Applicability.UNKNOWN
}

class VisualRequest internal constructor(
    val token: CaptureToken, val id: String, val openedNs: Long, val deadlineNs: Long,
    internal val intent: VisualRequestIntent,
) {
    val needsText: Boolean get() = intent.kind == VisualIntent.READ
}

internal data class VisualFrame(val capture: EvidenceCapture, val rotation: Int, val deadlineNs: Long)

internal data class VisualAnswer(
    val speech: String, val records: List<EvidenceId>, val expiresNs: Long, val focus: String? = null,
)

internal fun answerVisual(request: VisualRequest, world: WorldSnapshot, frame: VisualFrame?, now: Long): VisualAnswer? {
    fun answer(speech: String, ids: List<EvidenceId>, focus: String? = null): VisualAnswer =
        VisualAnswer(speech, ids, ids.minOf { world.evidenceRecords.getValue(it).expiresElapsedNs }, focus)
    val kind = request.intent.kind
    if (kind == VisualIntent.READ) {
        val reads = world.evidenceRecords.values.filter {
            it.evidence.id.token == request.token && it.evidence.id.producer == EvidenceProducer.OCR &&
                it.evidence.id.producerKey.startsWith("${request.id}:") &&
                it.evidence.capture.receivedElapsedNs >= request.openedNs
        }
        if (reads.isEmpty()) return null
        val lines = reads.filter {
            now < it.expiresElapsedNs && world.assessments[it.evidence.id]?.applicability == Applicability.CURRENT &&
                (it.evidence.detail as? EvidenceDetail.TextRegion)?.uncertainty
                    ?.none { flag -> flag in setOf(OcrUncertainty.CONFLICTING_TEXT, OcrUncertainty.DUPLICATE_LABEL) } == true
        }.take(5)
        val spoken = lines.mapNotNull { (it.evidence.value as? EvidenceValue.Text)?.text }
            .joinToString(". ").replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(170)
        return if (spoken.isBlank()) VisualAnswer("I couldn't read clear text. Reframe the text in the center and try again.",
            emptyList(), Long.MAX_VALUE) else answer("The camera read: $spoken", lines.map { it.evidence.id })
    }
    if (frame == null || frame.capture.token != request.token || frame.deadlineNs <= now ||
        frame.capture.receivedElapsedNs < request.openedNs) return null
    val observation = frame.capture.observationId
    fun SupportedCandidate.current() = record.evidence.id.observationId == observation &&
        now < record.expiresElapsedNs && assessment.applicability == Applicability.CURRENT
    data class Seen(val id: WorldObjectId, val name: String, val geometry: SupportedCandidate, val label: SupportedCandidate) {
        val supports get() = listOf(geometry.record.evidence.id, label.record.evidence.id)
    }
    val seen = world.objects.values.mapNotNull { obj ->
        val box = obj.lastSeenGeometry?.takeIf { it.current() } ?: return@mapNotNull null
        val label = obj.classes.filter { it.current() }.singleOrNull() ?: return@mapNotNull null
        if ((label.record.evidence.rawScore?.value ?: 0.0) < .30) return@mapNotNull null
        val name = (label.assessment.value as? EvidenceValue.Text)?.text ?: return@mapNotNull null
        Seen(obj.id, name, box, label)
    }
    fun unknown(speech: String) = VisualAnswer(speech, emptyList(), Long.MAX_VALUE)
    if (seen.isEmpty()) return unknown("I don't have clear object evidence yet. Try reframing the scene.")
    if (kind == VisualIntent.SCENE) {
        val names = seen.distinctBy { it.name }.take(4)
        return answer("In the latest camera view, possible matches include ${names.joinToString(", ") { it.name }}.",
            names.flatMap { it.supports }, seen.singleOrNull()?.name)
    }
    fun matches(name: String?) = seen.filter { it.name == if (name == "notebook") "book" else name }
    val matches = matches(request.intent.subject)
    if (matches.size > 1) return unknown("There are several possible matches. Try framing just one object.")
    val subject = matches.singleOrNull() ?: return unknown("I couldn't identify that in the current view. Try moving it into the camera view.")
    if (kind == VisualIntent.FIND) {
        val box = (subject.geometry.assessment.value as EvidenceValue.Box).box
        val x = (box.left + box.right) / 2
        val y = (box.top + box.bottom) / 2
        val horizontal = when (frame.rotation) { 90 -> 1 - y; 180 -> 1 - x; 270 -> y; else -> x }
        val direction = when { horizontal < .35 -> "left side"; horizontal > .65 -> "right side"; else -> "center" }
        return answer("A possible ${subject.name} is near the $direction of the camera image.", subject.supports, subject.name)
    }
    val reference = matches(request.intent.reference).singleOrNull()?.takeIf { it.id != subject.id }
        ?: return unknown("I need a clear view of one candidate for each object.")
    val relation = world.relations.firstOrNull {
        ((it.subject == subject.id && it.reference == reference.id) ||
            (it.subject == reference.id && it.reference == subject.id)) && it.candidate.current() &&
            it.candidate.record.evidence.frame is EvidenceFrame.Image &&
            (it.candidate.assessment.value as? EvidenceValue.Relation)?.kind in
            setOf(RelationKind.LEFT_OF, RelationKind.RIGHT_OF, RelationKind.ABOVE, RelationKind.BELOW)
    } ?: return unknown("I can't establish how those objects are positioned in the camera view.")
    val kindInImage = (relation.candidate.assessment.value as EvidenceValue.Relation).kind
    val directions = listOf(RelationKind.RIGHT_OF, RelationKind.BELOW, RelationKind.LEFT_OF, RelationKind.ABOVE)
    val reverse = if (relation.subject == subject.id) 0 else 2
    val rotated = directions[(directions.indexOf(kindInImage) + frame.rotation / 90 + reverse) % directions.size]
    val words = when (rotated) {
        RelationKind.LEFT_OF -> "to the left of"
        RelationKind.RIGHT_OF -> "to the right of"
        RelationKind.ABOVE -> "above"
        else -> "below"
    }
    return answer("In the camera image, the possible ${subject.name} is $words the possible ${reference.name}.",
        subject.supports + reference.supports + relation.candidate.record.evidence.id, subject.name)
}
