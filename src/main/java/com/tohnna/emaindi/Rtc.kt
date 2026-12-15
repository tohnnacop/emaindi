package com.tohnna.emaindi

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/** Everything WebRTC runs on this one thread, so nothing is closed while it is being used. */
object Rtc {
    val handler: Handler by lazy { Handler(HandlerThread("rtc").apply { start() }.looper) }

    fun run(block: () -> Unit) {
        handler.post { block() }
    }

    private var peerConnectionFactory: PeerConnectionFactory? = null

    fun factory(context: Context): PeerConnectionFactory {
        peerConnectionFactory?.let { return it }
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .createInitializationOptions()
        )
        val created = checkNotNull(PeerConnectionFactory.builder().createPeerConnectionFactory()) {
            "Failed to create PeerConnectionFactory"
        }
        peerConnectionFactory = created
        return created
    }

    // STUN always works as a fallback. After sign-in the server also sends TURN servers (a relay), which
    // is what makes calls and files work on mobile data and strict Wi-Fi.
    private val stun: List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
    )

    @Volatile
    var iceServers: List<PeerConnection.IceServer> = stun
        private set

    /** The list the server sent: [{urls, username, credential}, ...]. Empty or bad input keeps what we have. */
    fun setIceServers(servers: JSONArray?) {
        if (servers == null) return
        val list = ArrayList<PeerConnection.IceServer>()
        for (i in 0 until servers.length()) {
            val s = servers.optJSONObject(i) ?: continue
            val urls = ArrayList<String>()
            when (val raw = s.opt("urls")) {
                is String -> urls += raw
                is JSONArray -> for (j in 0 until raw.length()) {
                    raw.optString(j).takeIf { it.isNotEmpty() }?.let { urls += it }
                }
            }
            if (urls.isEmpty()) continue
            val builder = PeerConnection.IceServer.builder(urls)
            val user = s.optString("username")
            val password = s.optString("credential")
            if (user.isNotEmpty() && password.isNotEmpty()) builder.setUsername(user).setPassword(password)
            list += builder.createIceServer()
        }
        if (list.isNotEmpty()) iceServers = list
    }
}

/** One direct connection to another phone. Create and use it on the Rtc thread only. */
class RtcPeer(
    private val context: Context,
    private val onIce: (JSONObject) -> Unit,
    private val onState: (PeerConnection.PeerConnectionState) -> Unit,
    private val onChannel: (DataChannel) -> Unit = {}
) {
    private var closed = false
    private var remoteSet = false
    private val waitingIce = mutableListOf<IceCandidate>()
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null

    private val pc: PeerConnection = Rtc.factory(context).createPeerConnection(
        PeerConnection.RTCConfiguration(Rtc.iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY   // keeps working when the phone switches between Wi-Fi and mobile data
        },
        object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) = Rtc.run {
                if (!closed) onIce(JSONObject().put("mid", c.sdpMid).put("line", c.sdpMLineIndex).put("cand", c.sdp))
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = Rtc.run {
                if (!closed) onState(newState)
            }

            override fun onDataChannel(channel: DataChannel) = Rtc.run { if (!closed) onChannel(channel) }

            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onRenegotiationNeeded() {}
        }
    ) ?: error("Could not create a WebRTC connection")

    fun createChannel(label: String): DataChannel = pc.createDataChannel(label, DataChannel.Init())

    fun addMicrophone() {
        val factory = Rtc.factory(context)
        val source = factory.createAudioSource(MediaConstraints())
        val track = factory.createAudioTrack("mic", source)
        audioSource = source
        audioTrack = track
        pc.addTrack(track, listOf("voice"))
    }

    fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    fun offer(send: (String) -> Unit) {
        pc.createOffer(observer(onCreate = { setLocal(it, send) }), MediaConstraints())
    }

    fun answer(offerSdp: String, send: (String) -> Unit) {
        setRemote(SessionDescription(SessionDescription.Type.OFFER, offerSdp)) {
            pc.createAnswer(observer(onCreate = { setLocal(it, send) }), MediaConstraints())
        }
    }

    fun setAnswer(sdp: String) = setRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp)) {}

    fun addIce(data: JSONObject) {
        val c = IceCandidate(data.optString("mid"), data.optInt("line"), data.optString("cand"))
        if (remoteSet) pc.addIceCandidate(c) else waitingIce += c
    }

    private fun setLocal(sdp: SessionDescription, send: (String) -> Unit) {
        pc.setLocalDescription(observer(onSet = { send(sdp.description) }), sdp)
    }

    private fun setRemote(sdp: SessionDescription, then: () -> Unit) {
        pc.setRemoteDescription(
            observer(onSet = {
                remoteSet = true
                waitingIce.forEach { pc.addIceCandidate(it) }
                waitingIce.clear()
                then()
            }),
            sdp
        )
    }

    private fun observer(onCreate: (SessionDescription) -> Unit = {}, onSet: () -> Unit = {}) =
        object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) = Rtc.run { if (!closed) onCreate(sdp) }
            override fun onSetSuccess() = Rtc.run { if (!closed) onSet() }
            override fun onCreateFailure(error: String) = Rtc.run {
                if (!closed) onState(PeerConnection.PeerConnectionState.FAILED)
            }
            override fun onSetFailure(error: String) = Rtc.run {
                if (!closed) onState(PeerConnection.PeerConnectionState.FAILED)
            }
        }

    fun close() {
        if (closed) return
        closed = true
        pc.dispose()
        audioSource?.dispose()
    }
}
