package com.beside.core.safety

import java.util.Locale

enum class VoiceFeedback(val speech: String) {
    ASK_AGAIN("Please say that again."),
    HELP("Say stop, hold the session, cancel, or repeat. Say start the packing task or start the sorting task."),
    PAUSE_CLARIFICATION("Say hold the session."),
    NOTHING_TO_REPEAT("I have nothing to repeat."),
    NO_GOAL("There is no current request to cancel."),
    GOAL_CANCELLED("Request cancelled."),
    CAMERA_REQUIRED("Enable the camera before requesting this task."),
    GOAL_PENDING("I got your request. I cannot guide you yet."),
    VISUAL_HELP("Ask what the camera sees, ask me to read text or locate an object, or ask about packing or sorting."),
    NO_VISUAL_EVIDENCE("I don't have usable camera evidence. Reframe the subject and try again."),
    VISUAL_DETECTOR_UNAVAILABLE("The object detector is unavailable."),
    VISUAL_EVIDENCE_REJECTED("I couldn't use the camera result. Ask again for a fresh view."),
    VISUAL_EVIDENCE_EXPIRED("The camera result expired before I could answer. Ask again for a fresh view."),
    NO_TEXT_EVIDENCE("I couldn't read text in time. Center the text in the camera and try again."),
    VISUAL_ANSWER(""),
}

internal enum class SpokenCommand { STOP, PAUSE, PAUSE_CLARIFICATION, RESUME, CANCEL, REPEAT, HELP, PACK, SORT, UNKNOWN }

internal fun interpretSpeech(alternatives: List<String>): SpokenCommand {
    if (alternatives.size !in 1..3 || alternatives.any { it.length !in 1..128 }) return SpokenCommand.UNKNOWN
    return alternatives.map { phrase ->
        val text = phrase.trim().lowercase(Locale.ROOT).trimEnd('.', '?', '!')
            .replace('-', ' ').replace(Regex(" +"), " ")
            .removePrefix("please ").removeSuffix(" please")
        when (text) {
            "stop", "stop session", "end session", "end the session" -> SpokenCommand.STOP
            "pause", "paws" -> SpokenCommand.PAUSE_CLARIFICATION
            "pause session", "pause the session", "hold the session" -> SpokenCommand.PAUSE
            "resume", "resume session", "resume the session", "continue the session" -> SpokenCommand.RESUME
            "cancel", "cancel request", "cancel the request" -> SpokenCommand.CANCEL
            "repeat", "repeat that", "say that again" -> SpokenCommand.REPEAT
            "help", "clarify", "what can i say", "what can i say here" -> SpokenCommand.HELP
            "pack a", "start pack a", "help me with pack a", "start the packing task" -> SpokenCommand.PACK
            "sort b", "start sort b", "help me with sort b", "start the sorting task" -> SpokenCommand.SORT
            else -> SpokenCommand.UNKNOWN
        }
    }.distinct().singleOrNull() ?: SpokenCommand.UNKNOWN
}

class RecognitionTurn internal constructor(
    val token: CaptureToken,
    val id: Long,
    val openedNs: Long,
    val deadlineNs: Long,
    val model: String,
    val objectVocabulary: List<String>,
)

data class TranscriptCandidate(
    val turn: RecognitionTurn,
    val observedNs: Long,
    val alternatives: List<String>,
    val final: Boolean,
)

enum class VoiceDelivery { AUTHORIZED, ACCEPTED, START_COMMITTED, STARTED, COMPLETED,
    INTERRUPTED, CANCELLED_BEFORE_START, UNKNOWN }

class VoiceTicket internal constructor(
    val token: CaptureToken,
    val id: Long,
    val message: VoiceFeedback,
    val startByNs: Long,
    val finishByNs: Long,
    internal val answer: VisualAnswer? = null,
    internal val visualRequest: VisualRequest? = null,
) {
    val speech: String get() = answer?.speech ?: message.speech
    val hasVisualEvidence: Boolean get() = visualRequest != null
}
