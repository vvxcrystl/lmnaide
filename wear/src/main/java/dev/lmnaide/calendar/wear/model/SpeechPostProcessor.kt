package dev.lmnaide.calendar.wear.model

private val STRIP_PHRASES = Regex(
    """\bremember\s+to\b""",
    RegexOption.IGNORE_CASE,
)
private val DOTTED_MERIDIEM = Regex(
    """(?<![a-zA-Z])([ap])\.m(?:\.(?![a-zA-Z])|(?![a-zA-Z.]))""",
    RegexOption.IGNORE_CASE,
)
private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.;:!?])""")
private val REPEATED_PUNCT = Regex("""([,.;:!?])\s*[,.;:!?]+""")
private val MULTI_SPACE = Regex("""\s+""")

/**
 * Post-processes speech-to-text transcripts from watch dictation, normalizing dotted
 * meridiems ("p.m." / "a.m.") and stripping known transcription artifacts like "remember to".
 */
fun cleanSpeechTranscript(text: String): String {
    val normalized = DOTTED_MERIDIEM.replace(text) { "${it.groupValues[1].lowercase()}m" }
    if (!STRIP_PHRASES.containsMatchIn(normalized)) return normalized.trim()
    return normalized
        .replace(STRIP_PHRASES, "")
        .replace(SPACE_BEFORE_PUNCT, "$1")
        .replace(REPEATED_PUNCT, "$1")
        .replace(MULTI_SPACE, " ")
        .trim(' ', ',', ';', ':', '-', '–', '—', '.')
}
