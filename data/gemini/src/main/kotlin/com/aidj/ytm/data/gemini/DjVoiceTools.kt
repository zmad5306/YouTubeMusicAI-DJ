package com.aidj.ytm.data.gemini

import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.DjVoiceAction
import com.aidj.ytm.core.model.VibeProfile

/** Function tools exposed to the conversational (Gemini Live) DJ, and their mapping to [DjVoiceAction]. */
object DjVoiceTools {
    const val STEER_MUSIC = "steer_music"
    const val PLAY_SONG = "play_song"
    const val SKIP_TRACK = "skip_track"
    const val LOVE_TRACK = "love_track"
    const val DISLIKE_TRACK = "dislike_track"
    const val SWITCH_DIRECTION = "switch_direction"
    const val PAUSE_MUSIC = "pause_music"
    const val RESUME_MUSIC = "resume_music"
    const val WHATS_PLAYING = "whats_playing"
    const val START_STATION = "start_station"
    const val SAVE_STATION = "save_station"
    const val SET_DJ_VOICE = "set_dj_voice"
    const val SET_TALK_FREQUENCY = "set_talk_frequency"

    val declarations: List<LiveToolDeclaration> = listOf(
        LiveToolDeclaration(
            name = STEER_MUSIC,
            description = "Change what kind of music the radio station plays (mood, genre, era, energy, artists, activity). " +
                "Use for requests like 'play some 90s hip hop', 'something more chill', 'more like this but faster'.",
            params = listOf(
                LiveToolParam("request", LiveToolParam.Type.STRING, "The listener's music request, in their words, made specific.", required = true),
                LiveToolParam("change_now", LiveToolParam.Type.BOOLEAN, "true to cut the current song now; false to change after the current song. Default true."),
            ),
        ),
        LiveToolDeclaration(
            name = PLAY_SONG,
            description = "Play one specific song or artist right now (e.g. 'play Mr. Brightside', 'play some Taylor Swift'), then keep the station going around it.",
            params = listOf(
                LiveToolParam("query", LiveToolParam.Type.STRING, "Song title and/or artist to search for.", required = true),
            ),
        ),
        LiveToolDeclaration(SKIP_TRACK, "Skip the current song."),
        LiveToolDeclaration(LOVE_TRACK, "The listener loves the current song: like it and keep this vibe going."),
        LiveToolDeclaration(DISLIKE_TRACK, "The listener dislikes the current song: skip it and avoid this artist for a while."),
        LiveToolDeclaration(SWITCH_DIRECTION, "Take the station in a noticeably different musical direction."),
        LiveToolDeclaration(PAUSE_MUSIC, "Pause the music."),
        LiveToolDeclaration(RESUME_MUSIC, "Resume the music."),
        LiveToolDeclaration(WHATS_PLAYING, "Get the current song, artist, station vibe and what's coming up next."),
        LiveToolDeclaration(
            name = START_STATION,
            description = "Start one of the listener's saved or built-in stations by name.",
            params = listOf(LiveToolParam("name", LiveToolParam.Type.STRING, "Station name.", required = true)),
        ),
        LiveToolDeclaration(
            name = SAVE_STATION,
            description = "Save the current vibe as a station the listener can come back to.",
            params = listOf(LiveToolParam("name", LiveToolParam.Type.STRING, "Optional station name.")),
        ),
        LiveToolDeclaration(
            name = SET_DJ_VOICE,
            description = "Turn the DJ's spoken song introductions on or off.",
            params = listOf(LiveToolParam("enabled", LiveToolParam.Type.BOOLEAN, "true = DJ talks between songs.", required = true)),
        ),
        LiveToolDeclaration(
            name = SET_TALK_FREQUENCY,
            description = "Change how often the DJ talks between songs.",
            params = listOf(
                LiveToolParam(
                    "frequency",
                    LiveToolParam.Type.STRING,
                    "How chatty the DJ should be.",
                    required = true,
                    enumValues = DjTalkFrequency.entries.map { it.name },
                ),
            ),
        ),
    )

    fun toAction(call: LiveFunctionCall): DjVoiceAction {
        val a = call.args
        return when (call.name) {
            STEER_MUSIC -> a["request"]?.takeIf { it.isNotBlank() }
                ?.let { DjVoiceAction.Steer(it, changeNow = a["change_now"]?.toBooleanStrictOrNull() ?: true) }
                ?: DjVoiceAction.SwitchDirection
            PLAY_SONG -> a["query"]?.takeIf { it.isNotBlank() }?.let { DjVoiceAction.PlaySong(it) }
                ?: DjVoiceAction.Unknown(call.name)
            SKIP_TRACK -> DjVoiceAction.Skip
            LOVE_TRACK -> DjVoiceAction.Love
            DISLIKE_TRACK -> DjVoiceAction.Dislike
            SWITCH_DIRECTION -> DjVoiceAction.SwitchDirection
            PAUSE_MUSIC -> DjVoiceAction.Pause
            RESUME_MUSIC -> DjVoiceAction.Resume
            WHATS_PLAYING -> DjVoiceAction.WhatsPlaying
            START_STATION -> a["name"]?.takeIf { it.isNotBlank() }?.let { DjVoiceAction.StartStation(it) }
                ?: DjVoiceAction.Unknown(call.name)
            SAVE_STATION -> DjVoiceAction.SaveStation(a["name"]?.takeIf { it.isNotBlank() })
            SET_DJ_VOICE -> DjVoiceAction.SetDjVoice(a["enabled"]?.toBooleanStrictOrNull() ?: true)
            SET_TALK_FREQUENCY -> a["frequency"]
                ?.let { f -> DjTalkFrequency.entries.firstOrNull { it.name.equals(f.trim(), ignoreCase = true) } }
                ?.let { DjVoiceAction.SetTalkFrequency(it) }
                ?: DjVoiceAction.Unknown(call.name)
            else -> DjVoiceAction.Unknown(call.name)
        }
    }
}

/** Context snapshot used to build the Live DJ system instruction. */
data class LiveDjContext(
    val persona: DjPersonaPreset,
    val stationTitle: String,
    val vibe: VibeProfile?,
    val nowPlayingTitle: String?,
    val nowPlayingArtist: String?,
    val upNext: List<String> = emptyList(),
    val recentConversation: List<Pair<String, String>> = emptyList(),
)

object LivePromptBuilder {
    fun buildSystemInstruction(ctx: LiveDjContext): String = buildString {
        appendLine(ctx.persona.systemPromptStyle)
        appendLine(
            "You are the listener's personal AI radio DJ. They are DRIVING: keep every spoken reply to one or two short " +
                "sentences, never ask them to look at or touch the screen, and never read out lists.",
        )
        appendLine(
            "When the listener asks for anything about the music, CALL A TOOL to do it (steer_music, play_song, skip_track, " +
                "love_track, dislike_track, switch_direction, pause_music, resume_music, start_station, save_station, " +
                "set_dj_voice, set_talk_frequency). Don't just describe what you would do. After a tool call, confirm briefly " +
                "in character, e.g. 'You got it, nineties hip hop coming up.'",
        )
        appendLine("Use whats_playing whenever you need to know the current song. Don't guess.")
        appendLine("If you didn't understand, ask one very short clarifying question.")
        appendLine()
        appendLine("STATION: ${ctx.stationTitle}")
        ctx.vibe?.let {
            appendLine("CURRENT VIBE: ${it.summary} (genres: ${it.genres.joinToString(", ")}; energy ${it.energy}/10; era ${it.era})")
        }
        if (!ctx.nowPlayingTitle.isNullOrBlank()) {
            appendLine("NOW PLAYING (at session start): ${ctx.nowPlayingTitle} by ${ctx.nowPlayingArtist.orEmpty()}")
        }
        if (ctx.upNext.isNotEmpty()) appendLine("UP NEXT: ${ctx.upNext.take(3).joinToString("; ")}")
        if (ctx.recentConversation.isNotEmpty()) {
            appendLine("EARLIER IN THIS DRIVE:")
            ctx.recentConversation.takeLast(6).forEach { (speaker, text) -> appendLine("- $speaker: ${text.take(160)}") }
        }
    }
}
