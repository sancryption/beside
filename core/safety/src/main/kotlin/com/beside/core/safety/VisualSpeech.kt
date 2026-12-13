package com.beside.core.safety

import com.beside.core.evidence.*
import com.beside.core.ocr.OcrUncertainty
import com.beside.core.world_model.*
import java.util.Locale
import kotlin.math.hypot

internal enum class VisualIntent { SCENE, READ, FIND, VISIBILITY, COUNT, RELATION, PACK, SORT, ORGANIZE, NEXT, CHECK, REPEAT, PAUSE }
internal data class VisualRequestIntent(val kind: VisualIntent, val subject: String? = null,
    val reference: String? = null, val otherObjects: Boolean = false, val proximity: Boolean = false)

private val location = Regex("^(?:where (?:is|are|was|were|can i find|did (?:i|we) (?:put|keep|leave|place))|find|locate) (.+)$")
private val viewing = Regex("^(?:do you )?(?:see|spot|make out|look for) (.+)$")
private val visible = Regex("^(?:is|are) (.+?) (?:visible|in (?:the )?(?:camera )?view)$")
private val currentViewModifier = Regex("(?: (?:now|yet|again|right now|this time|at the moment))+$")
private val countSubject = Regex("^(?:how many (.+?)(?: (?:can you see|are visible|are in view))?|count (?:the )?(.+))$")
private val relationship = Regex("^(?:is|are|do you see|see) (?:there )?(.+?) (to the (?:left|right) of|above|below|next to|near|beside) (.+)$")
private val unsupported = setOf("not", "never", "don't", "dont", "didn't", "didnt", "without", "road",
    "cross", "traffic", "medication", "dose", "drive", "payment", "emergency", "burning", "hazardous")
private val prefixes = Regex("^(?:(?:can|could|would) you |please |help me |tell me )+")
private val articles = Regex("^(?:the|my|our|a|an|some) +")
private val frontOfMe = Regex("^(?:what is|what's|whats|what) (?:in ?front of|ahead of) me$")
private val pronouns = setOf("it", "that", "this", "one", "that one", "this one", "them")
internal val visualObjectAliases = mapOf("fridge" to "refrigerator", "computer mouse" to "mouse",
    "remote control" to "remote", "cellphone" to "cell phone", "mobile phone" to "cell phone",
    "phone" to "cell phone", "power adaptor" to "power adapter", "tea towel" to "dish towel",
    "barstool" to "bar stool", "eye glasses" to "glasses",
    "headphone" to "headphones", "head phones" to "headphones", "earphones" to "earbuds",
    "charging cable" to "cable", "spectacles" to "glasses", "torch" to "flashlight",
    "electric fan" to "fan", "pedestal fan" to "standing fan", "desk fan" to "table fan")

private val fanVariants = setOf("fan", "ceiling fan", "standing fan", "table fan")
private fun visualClassMatches(subject: String?, label: String): Boolean =
    subject == label || (subject == "fan" && label in fanVariants)

private val soundReplacements = listOf("ph" to "f", "ght" to "t", "ck" to "k", "wr" to "r")
private val soundVowels = Regex("[aeiouy]+")
private val repeatedSounds = Regex("(.)\\1+")
private val silentEnding = Regex("e(?=s?$)")
private val voicingPairs = setOf("bp", "dt", "fv", "gk", "sz")

private fun objectSound(name: String): String {
    val joined = soundReplacements.fold(name.replace(" ", "")) { text, (from, to) -> text.replace(from, to) }
    return joined.replace(silentEnding, "").replace(soundVowels, "_").replace(repeatedSounds, "$1")
}

private fun differsByVoicing(first: String, second: String): Boolean {
    if (first.length != second.length) return false
    val index = first.indices.filter { first[it] != second[it] }.singleOrNull() ?: return false
    val left = first[index]
    val right = second[index]
    return "${minOf(left, right)}${maxOf(left, right)}" in voicingPairs
}

/** Exact labels and ordinary aliases win. Longer sound-alikes must agree on a single label. */
internal fun visualLabelMatches(name: String, vocabulary: Set<String>): Set<String> {
    if (name in vocabulary) return setOf(name)
    val alias = visualObjectAliases[name] ?: name
    if (alias in vocabulary) return setOf(alias)
    if (alias == "notebook" && "book" in vocabulary) return setOf("book")
    val plurals = vocabulary.filterTo(mutableSetOf()) { "${it}s" == alias || "${it}es" == alias }
    if (plurals.isNotEmpty() || alias.count(Char::isLetter) < 7) return plurals
    val sound = objectSound(alias)
    val candidates = vocabulary.filter { it.count(Char::isLetter) >= 7 }.associateWith(::objectSound)
    val sameSound = candidates.filterValues { it == sound }.keys
    return sameSound.ifEmpty { candidates.filterValues { differsByVoicing(sound, it) }.keys }
}

internal fun interpretVisualSpeech(alternatives: List<String>, resolveLabel: (String) -> String): List<VisualRequestIntent>? {
    if (alternatives.size !in 1..3 || alternatives.any { it.length !in 1..128 }) return null
    return alternatives.map { visualIntent(it, resolveLabel) ?: return null }.distinct()
}

private fun visualIntent(phrase: String, resolveLabel: (String) -> String): VisualRequestIntent? {
    val text = phrase.lowercase(Locale.ROOT).replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}' ]"), " ").trim().replace(Regex(" +"), " ")
        .removePrefix("hey beside ").removeSuffix(" please").replaceFirst(prefixes, "")
    val words = text.split(' ').toSet()
    fun has(vararg options: String) = options.any(words::contains)
    fun intent(kind: VisualIntent) = VisualRequestIntent(kind)
    fun entity(value: String) = value.replaceFirst(articles, "").takeIf {
        it.length in 1..36 && it.split(' ').size <= 4 && " and " !in it && " or " !in it
    }?.let { if (it in pronouns) "it" else resolveLabel(it) }
    if (text in setOf("i didn't understand", "i did not understand", "i didn't catch that"))
        return intent(VisualIntent.REPEAT)
    if (words.any(unsupported::contains)) return null
    if (Regex("^(stop|pause|hold on|wait) (?:for )?(?:a |one )?(moment|second|bit)$").matches(text))
        return intent(VisualIntent.PAUSE)
    if (has("stop", "pause", "cancel", "resume", "and", "then", "or")) return null
    val currentView = text.replace(currentViewModifier, "")
    relationship.matchEntire(currentView)?.let {
        val proximity = it.groupValues[2] in setOf("near", "beside", "next to")
        val subject = if (it.groupValues[1] in setOf("anything", "something", "any objects")) null
            else entity(it.groupValues[1]) ?: return null
        if (subject == null && !proximity) return null
        val reference = entity(it.groupValues[3]) ?: return null
        return VisualRequestIntent(VisualIntent.RELATION, subject, reference, proximity = proximity)
    }
    if (frontOfMe.matches(currentView)) return intent(VisualIntent.SCENE)
    location.matchEntire(currentView)?.let {
        return VisualRequestIntent(VisualIntent.FIND, entity(it.groupValues[1]) ?: return null)
    }
    countSubject.matchEntire(currentView)?.let {
        val subject = it.groupValues[1].ifEmpty { it.groupValues[2] }
        return VisualRequestIntent(VisualIntent.COUNT, entity(subject) ?: return null)
    }
    (viewing.matchEntire(currentView) ?: visible.matchEntire(currentView))?.let {
        return VisualRequestIntent(VisualIntent.VISIBILITY, entity(it.groupValues[1]) ?: return null)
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
    return options.singleOrNull()?.let { kind ->
        VisualRequestIntent(kind, otherObjects = kind == VisualIntent.SCENE && has("else", "other"))
    }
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
    internal val mentioned: Set<String> = emptySet(),
    internal val retried: Boolean = false,
) {
    val needsText: Boolean get() = intent.kind == VisualIntent.READ
    val describesScene: Boolean get() = intent.kind == VisualIntent.SCENE
    val intentName: String get() = intent.kind.name
    val searchLabel: String? get() = intent.subject.takeIf { intent.kind in setOf(VisualIntent.FIND, VisualIntent.VISIBILITY) }
    fun matchesSearchLabel(label: String): Boolean = visualClassMatches(searchLabel, label)
}

internal data class VisualFrame(val capture: EvidenceCapture, val rotation: Int, val deadlineNs: Long)

enum class VisualCaptureFailure { QUALITY, DETECTOR_UNAVAILABLE, EVIDENCE_REJECTED, EXPIRED }

internal data class VisualAnswer(
    val speech: String, val records: List<EvidenceId>, val expiresNs: Long, val focus: String? = null,
    val mentioned: Set<String>? = null,
)

internal fun answerVisual(request: VisualRequest, world: WorldSnapshot, frame: VisualFrame?, now: Long): VisualAnswer? {
    fun answer(speech: String, ids: List<EvidenceId>, focus: String? = null, mentioned: Set<String>? = null): VisualAnswer =
        VisualAnswer(speech, ids, ids.minOf { world.evidenceRecords.getValue(it).expiresElapsedNs }, focus, mentioned)
    val kind = request.intent.kind
    if (kind == VisualIntent.READ) {
        val reads = world.evidenceRecords.values.filter {
            it.evidence.id.token == request.token && it.evidence.id.producer == EvidenceProducer.OCR &&
                it.evidence.id.producerKey.startsWith("${request.id}:") &&
                it.evidence.capture.receivedElapsedNs >= request.openedNs
        }
        if (reads.none { now < it.expiresElapsedNs }) return null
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
    if (seen.isEmpty()) return unknown(if (request.searchLabel != null)
        "I couldn't identify that object in the current camera view."
        else "I don't have clear object evidence in the current camera view.")
    if (kind == VisualIntent.SCENE) {
        val names = seen.filterNot { it.name in request.mentioned }.distinctBy { it.name }.take(4)
        if (names.isEmpty()) return unknown("I couldn't identify any additional objects in the current camera view.")
        return answer("In the latest camera view, possible matches include ${names.joinToString(", ") { it.name }}.",
            names.flatMap { it.supports }, seen.singleOrNull()?.name, request.mentioned + names.map { it.name })
    }
    fun matches(name: String?) = seen.filter { visualClassMatches(name, it.name) }.ifEmpty {
        if (name == "notebook") seen.filter { it.name == "book" } else emptyList()
    }
    if (kind == VisualIntent.COUNT) {
        val name = request.intent.subject
        val exact = matches(name)
        val candidates = exact.ifEmpty {
            seen.filter { "${it.name}s" == name || (it.name.endsWith("x") && "${it.name}es" == name) }
        }
        if (candidates.isEmpty()) return unknown("I couldn't get a reliable count for that object in this view.")
        val boxes = candidates.map { (it.geometry.assessment.value as EvidenceValue.Box).box }
        if (boxes.indices.any { i -> (0 until i).any { j -> boxes[i].iou(boxes[j]) > 0 } })
            return unknown("The possible matches overlap in the camera image. Try separating them for a count.")
        val unit = if (candidates.size == 1) "match" else "matches"
        return answer("In the current camera view, I found ${candidates.size} possible $unit for ${name}.",
            candidates.flatMap { it.supports })
    }
    if (kind == VisualIntent.RELATION && request.intent.proximity) {
        val reference = matches(request.intent.reference).singleOrNull()
            ?: return unknown("I need a clear view of one possible ${request.intent.reference}.")
        val anchor = (reference.geometry.assessment.value as EvidenceValue.Box).box
        val subjects = if (request.intent.subject == null) seen else matches(request.intent.subject)
        if (request.intent.subject != null && subjects.size != 1)
            return unknown("I need a clear view of one possible ${request.intent.subject}.")
        val nearby = subjects.filter { other ->
            val box = (other.geometry.assessment.value as EvidenceValue.Box).box
            other.id != reference.id && box.iou(anchor) == 0.0 &&
                hypot((box.left + box.right - anchor.left - anchor.right) / 2,
                    (box.top + box.bottom - anchor.top - anchor.bottom) / 2) < .12
        }.distinctBy { it.name }.take(3)
        if (nearby.isEmpty()) return unknown("I couldn't identify another object close to the possible ${reference.name} in the camera image.")
        return answer("In the camera image, possible matches close to the ${reference.name} include ${nearby.joinToString { it.name }}.",
            reference.supports + nearby.flatMap { it.supports }, reference.name)
    }
    val matches = matches(request.intent.subject)
    if (matches.size > 1) return unknown("There are several possible matches. Try framing just one object.")
    val subject = matches.singleOrNull() ?: return unknown("I couldn't identify that object in the current camera view.")
    if (kind == VisualIntent.VISIBILITY) {
        return answer("I can see a possible ${subject.name} in the current camera view.", subject.supports, subject.name)
    }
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
