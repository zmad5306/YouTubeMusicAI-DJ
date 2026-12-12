package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjVoiceAction

/** One recognised word from the offline recognizer, with its confidence (0..1). */
data class RecognizedWord(val word: String, val confidence: Double = 1.0)

/** Outcome of parsing an offline recognizer result for the "Hey DJ" wake phrase. */
sealed interface WakeParse {
    /** No (confident) wake phrase found. Ignore. */
    data object NotWake : WakeParse

    /** Just "Hey DJ", so open the mic for a full request. */
    data object WakeOnly : WakeParse

    /** "Hey DJ, skip" etc., an instant offline command. */
    data class Command(val action: DjVoiceAction, val phrase: String) : WakeParse

    /** "Hey DJ, play some 90s hip hop", a free-form request that needs Gemini. */
    data class Request(val wakeEndIndex: Int) : WakeParse
}

/**
 * Pure, offline grammar for the wake phrase and instant driving commands. Shared by the
 * Vosk wake-word engine (which also builds its constrained grammar from [grammarPhrases]).
 */
object QuickVoiceCommandParser {
    const val UNKNOWN_TOKEN = "[unk]"

    /** Accepted wake phrases (all words verified present in the Vosk small English model). */
    val wakePhrases: List<List<String>> = listOf(
        listOf("hey", "dj"),
        listOf("hey", "deejay"),
        listOf("okay", "dj"),
    )

    private val commandPhrases: Map<String, DjVoiceAction> = buildMap {
        listOf(
            "skip", "skip it", "skip this", "skip song", "skip this song", "skip the song",
            "next", "next song", "next track", "play the next song",
        ).forEach { put(it, DjVoiceAction.Skip) }
        listOf(
            "love this", "love it", "i love this", "love this song", "i love this song", "i love it",
        ).forEach { put(it, DjVoiceAction.Love) }
        listOf(
            "i hate this", "hate this", "i hate this song", "not this", "not this song",
            "i don't like this", "don't like this", "dislike", "dislike this",
        ).forEach { put(it, DjVoiceAction.Dislike) }
        listOf(
            "change it up", "switch it up", "something else", "play something else",
            "change direction", "switch direction", "change the vibe", "new vibe",
        ).forEach { put(it, DjVoiceAction.SwitchDirection) }
        listOf(
            "pause", "stop", "pause the music", "stop the music", "pause music", "stop music",
        ).forEach { put(it, DjVoiceAction.Pause) }
        listOf(
            "play", "resume", "keep playing", "play music", "resume music", "start the music",
        ).forEach { put(it, DjVoiceAction.Resume) }
        listOf(
            "mute", "be quiet", "quiet", "mute dj", "stop talking", "mute yourself",
        ).forEach { put(it, DjVoiceAction.SetDjVoice(false)) }
        listOf(
            "voice on", "talk to me", "start talking", "you can talk",
        ).forEach { put(it, DjVoiceAction.SetDjVoice(true)) }
        listOf(
            "what's playing", "what is playing", "what is this", "what song is this",
            "what's this song", "who is this",
        ).forEach { put(it, DjVoiceAction.WhatsPlaying) }
    }

    /** Phrases fed to the constrained offline recognizer grammar. */
    val grammarPhrases: List<String> by lazy {
        buildList {
            wakePhrases.forEach { wake ->
                val w = wake.joinToString(" ")
                add(w)
                add("$w $UNKNOWN_TOKEN")
                commandPhrases.keys.forEach { add("$w $it") }
            }
            add(UNKNOWN_TOKEN)
        }
    }

    fun parse(text: String): WakeParse =
        parse(text.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }.map { RecognizedWord(it) }, 0.0)

    /**
     * @param minWakeConfidence average confidence the wake words must reach (see WakeWordSensitivity).
     */
    fun parse(words: List<RecognizedWord>, minWakeConfidence: Double): WakeParse {
        if (words.isEmpty()) return WakeParse.NotWake
        val tokens = words.map { normalize(it.word) }

        var wakeStart = -1
        var wakeLen = 0
        for (i in tokens.indices) {
            val match = wakePhrases.firstOrNull { phrase ->
                i + phrase.size <= tokens.size && phrase.indices.all { tokens[i + it] == phrase[it] }
            }
            if (match != null) {
                wakeStart = i
                wakeLen = match.size
                break
            }
        }
        if (wakeStart < 0) return WakeParse.NotWake

        val wakeConfidence = words.subList(wakeStart, wakeStart + wakeLen).map { it.confidence }.average()
        if (wakeConfidence < minWakeConfidence) return WakeParse.NotWake

        val remainder = tokens.drop(wakeStart + wakeLen)
        if (remainder.isEmpty()) return WakeParse.WakeOnly

        val hasUnknown = remainder.any { it == UNKNOWN_TOKEN }
        val phrase = remainder.filter { it != UNKNOWN_TOKEN }.joinToString(" ")
        if (!hasUnknown) {
            commandPhrases[phrase]?.let { return WakeParse.Command(it, phrase) }
        }
        if (phrase.isEmpty() && !hasUnknown) return WakeParse.WakeOnly
        return WakeParse.Request(wakeEndIndex = wakeStart + wakeLen)
    }

    /** Matches a plain transcript (no wake phrase) against the instant commands. */
    fun matchCommand(transcript: String): DjVoiceAction? {
        val cleaned = transcript.lowercase()
            .replace(Regex("[^a-z' ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map(::normalize)
            .joinToString(" ")
        return commandPhrases[cleaned]
    }

    private fun normalize(word: String): String = when (val w = word.lowercase().trim()) {
        "d.j.", "d.j", "dee-jay" -> "dj"
        "ok" -> "okay"
        else -> w
    }
}
