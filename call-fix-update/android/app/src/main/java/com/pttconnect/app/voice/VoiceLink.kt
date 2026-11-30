package com.pttconnect.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import io.livekit.android.AudioOptions
import io.livekit.android.AudioType
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.audio.NoAudioHandler
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.RemoteParticipant
import io.livekit.android.room.track.DataPublishReliability
import io.livekit.android.room.track.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

sealed interface VoiceEvent {
    data object Connected : VoiceEvent
    data object Reconnecting : VoiceEvent
    data object Reconnected : VoiceEvent
    data class Disconnected(val reason: String) : VoiceEvent
    /** A remote user's microphone track became audible (= they are transmitting). */
    data class RemoteTalkStart(val userId: String, val name: String) : VoiceEvent
    data class RemoteTalkEnd(val userId: String) : VoiceEvent
    data class Participants(val names: List<String>) : VoiceEvent
    /** Fast "I'm keying up" hint sent over the data channel before audio arrives. */
    data class Signal(val userId: String, val name: String, val text: String) : VoiceEvent
}

/**
 * Thin wrapper around a LiveKit Room = one PTT channel.
 *
 * Microphone policy: the mic track exists ONLY while transmitting. On release the track is
 * unpublished and stopped, so Android's recording indicator goes off and no audio is captured
 * while idle. Re-publishing on the next press costs ~100–300 ms, covered by the talk-permit tone.
 */
class VoiceLink(private val appContext: Context, private val scope: CoroutineScope) {
    private var room: Room? = null
    private var eventsJob: Job? = null
    private var userDisconnect = false

    private val _events = MutableSharedFlow<VoiceEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<VoiceEvent> = _events

    val isConnected get() = room != null

    suspend fun connect(url: String, token: String) {
        disconnect()
        userDisconnect = false
        // MEDIA audio mode instead of the default CALL mode: the phone must NOT think a call is in progress
        // while we're only listening (that blocked WhatsApp voice notes and interfered with real calls).
        // Audio focus is taken only while someone is talking (see holdFocus).
        val r = LiveKit.create(
            appContext,
            RoomOptions(adaptiveStream = false, dynacast = false),
            LiveKitOverrides(audioOptions = AudioOptions(
                audioOutputType = AudioType.CustomAudioType(AudioManager.MODE_NORMAL, PLAYBACK_ATTRS, AudioManager.STREAM_MUSIC),
                audioHandler = NoAudioHandler(),
            )),
        )
        room = r
        eventsJob = scope.launch { r.events.collect { handle(r, it) } }
        r.connect(url, token)
        _events.emit(VoiceEvent.Connected)
        emitParticipants(r)
        // Someone may already be talking when we join.
        r.remoteParticipants.values.forEach { p ->
            if (p.getTrackPublication(Track.Source.MICROPHONE)?.track != null) {
                _events.emit(VoiceEvent.RemoteTalkStart(p.identity?.value ?: "", p.displayName()))
            }
        }
    }

    // ---------------------------------------------------------------- audio focus
    private val am = appContext.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null

    /** Briefly lowers other apps' audio (music, navigation) while someone talks; releases it straight after. */
    fun holdFocus(active: Boolean) {
        if (active && focus == null) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(PLAYBACK_ATTRS).setOnAudioFocusChangeListener { }.build()
            if (runCatching { am.requestAudioFocus(req) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req
        } else if (!active) {
            focus?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focus = null
        }
    }

    // ---------------------------------------------------------------- phone calls
    @Volatile private var incomingMuted = false

    /** During a phone call: stop receiving channel audio (server stops sending it); resume afterwards. */
    fun setIncomingMuted(muted: Boolean) {
        incomingMuted = muted
        room?.remoteParticipants?.values?.forEach { p ->
            p.trackPublications.values.filterIsInstance<RemoteTrackPublication>()
                .filter { it.kind == Track.Kind.AUDIO }.forEach { runCatching { it.setEnabled(!muted) } }
        }
    }

    /** Opens + publishes the microphone. Returns false if it failed (permission, no publish right). */
    suspend fun startMic(): Boolean {
        val lp = room?.localParticipant ?: return false
        return try { lp.setMicrophoneEnabled(true) } catch (e: Exception) { Log.w(TAG, "startMic", e); false }
    }

    /** Unpublishes and STOPS the microphone track (mic fully closed). Safe to call repeatedly. */
    fun stopMic() {
        val lp = room?.localParticipant ?: return
        try {
            lp.getTrackPublication(Track.Source.MICROPHONE)?.track?.let { lp.unpublishTrack(it, stopOnUnpublish = true) }
        } catch (e: Exception) { Log.w(TAG, "stopMic", e) }
    }

    fun signal(text: String) {
        val lp = room?.localParticipant ?: return
        scope.launch { runCatching { lp.publishData(text.toByteArray(), DataPublishReliability.RELIABLE, topic = "ptt") } }
    }

    fun disconnect() {
        holdFocus(false)
        userDisconnect = true
        eventsJob?.cancel(); eventsJob = null
        room?.let { r -> stopMicOf(r); r.disconnect(); r.release() }
        room = null
    }

    private fun stopMicOf(r: Room) = runCatching {
        r.localParticipant.getTrackPublication(Track.Source.MICROPHONE)?.track?.let { r.localParticipant.unpublishTrack(it) }
    }

    private suspend fun handle(r: Room, e: RoomEvent) {
        when (e) {
            is RoomEvent.TrackSubscribed -> if (e.track.kind == Track.Kind.AUDIO) {
                if (incomingMuted) runCatching { (e.publication as? RemoteTrackPublication)?.setEnabled(false) }
                _events.emit(VoiceEvent.RemoteTalkStart(e.participant.identity?.value ?: "", e.participant.displayName()))
            }
            is RoomEvent.TrackUnsubscribed -> if (e.track.kind == Track.Kind.AUDIO)
                _events.emit(VoiceEvent.RemoteTalkEnd(e.participant.identity?.value ?: ""))
            is RoomEvent.ParticipantConnected -> emitParticipants(r)
            is RoomEvent.ParticipantDisconnected -> {
                _events.emit(VoiceEvent.RemoteTalkEnd(e.participant.identity?.value ?: ""))
                emitParticipants(r)
            }
            is RoomEvent.DataReceived -> if (e.topic == "ptt" && e.participant != null)
                _events.emit(VoiceEvent.Signal(e.participant!!.identity?.value ?: "", e.participant!!.displayName(), String(e.data)))
            is RoomEvent.Reconnecting -> _events.emit(VoiceEvent.Reconnecting)
            is RoomEvent.Reconnected -> _events.emit(VoiceEvent.Reconnected)
            is RoomEvent.Disconnected -> if (!userDisconnect && room === r) {
                room = null
                _events.emit(VoiceEvent.Disconnected(e.reason.name))
            }
            else -> Unit
        }
    }

    private suspend fun emitParticipants(r: Room) {
        _events.emit(VoiceEvent.Participants(r.remoteParticipants.values.map { it.displayName() }.sorted()))
    }

    private fun RemoteParticipant.displayName() = name?.takeIf { it.isNotBlank() } ?: identity?.value?.take(8) ?: "?"

    companion object {
        private const val TAG = "VoiceLink"
        val PLAYBACK_ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}
