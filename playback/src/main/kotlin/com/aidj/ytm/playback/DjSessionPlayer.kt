package com.aidj.ytm.playback

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.aidj.ytm.core.model.PreviousButtonAction
import com.aidj.ytm.core.model.PreviousButtonDecision
import com.aidj.ytm.core.model.PreviousButtonPolicy
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Short text shown on the car's now-playing screen while the DJ is listening / thinking / replying. */
data class VoiceOverlay(val title: String, val subtitle: String)

/**
 * The player exposed to the MediaSession (Android Auto, steering wheel, notification).
 *
 * - Turns the steering-wheel / car ⏮ button into "Talk to DJ" (configurable), since Android Auto
 *   gives third-party media apps no other hardware button. A second press while listening submits.
 * - Overlays "Listening… / Thinking… / DJ reply" onto the now-playing metadata so the driver gets
 *   feedback at a glance.
 *
 * The orchestrator keeps driving the underlying ExoPlayer directly.
 */
@OptIn(UnstableApi::class)
class DjSessionPlayer(
    player: Player,
    private val previousAction: () -> PreviousButtonAction,
    private val isListening: () -> Boolean,
    private val overlay: () -> VoiceOverlay?,
    private val onStartVoiceTurn: () -> Unit,
    private val onSubmitVoiceTurn: () -> Unit,
) : ForwardingSimpleBasePlayer(player) {

    override fun getState(): State {
        val base = super.getState()
        val builder = base.buildUpon()

        // Always offer ⏮ while something is loaded so the car shows the button we repurpose.
        if (!base.timeline.isEmpty) {
            builder.setAvailableCommands(
                base.availableCommands.buildUpon()
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build(),
            )
        }

        val ov = overlay()
        if (ov != null && !base.timeline.isEmpty) {
            val md = base.currentMetadata.buildUpon()
                .setTitle(ov.title)
                .setDisplayTitle(ov.title)
                .setArtist(ov.subtitle)
                .setSubtitle(ov.subtitle)
                .build()
            builder.setPlaylist(base.timeline, base.currentTracks, md)
        }
        return builder.build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val isPreviousPress = seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS ||
            seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        if (!isPreviousPress) return super.handleSeek(mediaItemIndex, positionMs, seekCommand)

        return when (PreviousButtonPolicy.decide(previousAction(), isListening())) {
            PreviousButtonDecision.START_VOICE_TURN -> {
                onStartVoiceTurn()
                Futures.immediateVoidFuture()
            }
            PreviousButtonDecision.SUBMIT_VOICE_TURN -> {
                onSubmitVoiceTurn()
                Futures.immediateVoidFuture()
            }
            PreviousButtonDecision.RESTART_TRACK -> {
                player.seekTo(0L)
                Futures.immediateVoidFuture()
            }
            PreviousButtonDecision.PASS_THROUGH -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
    }

    /** Re-reads the overlay / button policy (call on the main thread when voice state changes). */
    fun refresh() = invalidateState()
}
