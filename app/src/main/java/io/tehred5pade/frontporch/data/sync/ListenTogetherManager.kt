package io.tehred5pade.frontporch.data.sync

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import io.tehred5pade.frontporch.service.PlaybackQueueController
import io.tehred5pade.frontporch.service.PlaybackSessionHolder
import io.tehred5pade.frontporch.service.QueueVideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.math.abs

enum class RoomRole { HOST, PARTICIPANT, NONE }

data class RoomParticipant(
    val id: String,
    val name: String,
    val isHost: Boolean
)

data class ListenTogetherState(
    val roomId: String = "",
    val role: RoomRole = RoomRole.NONE,
    val hostName: String = "Host",
    val videoId: String = "",
    val title: String = "",
    val channelName: String = "",
    val artworkUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val timestampMs: Long = 0L,
    val queue: List<QueueVideoItem> = emptyList(),
    val participants: List<RoomParticipant> = emptyList()
)

class ListenTogetherManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val queueController: PlaybackQueueController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncLoopJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private val clientSockets = mutableListOf<Socket>()
    private var clientSocket: Socket? = null
    private var webSocket: WebSocket? = null

    private val localParticipantId = UUID.randomUUID().toString().take(8)

    private val _roomState = MutableStateFlow(ListenTogetherState())
    val roomState: StateFlow<ListenTogetherState> = _roomState.asStateFlow()

    companion object {
        private const val TAG = "ListenTogether"
        const val DEFAULT_PORT = 8989
        const val PUBLIC_RELAY_URL = "wss://relay.frontporch.app/ws/room/"
    }

    /** Helper to get host local IP address on Wi-Fi network. */
    fun getLocalIpAddress(): String {
        return runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                InetAddress.getByAddress(
                    byteArrayOf(
                        (ipInt and 0xFF).toByte(),
                        (ipInt shr 8 and 0xFF).toByte(),
                        (ipInt shr 16 and 0xFF).toByte(),
                        (ipInt shr 24 and 0xFF).toByte()
                    )
                ).hostAddress.orEmpty()
            } else {
                "127.0.0.1"
            }
        }.getOrDefault("127.0.0.1")
    }

    /** Starts hosting a room on local Wi-Fi / LAN or Relay. */
    fun hostRoom(hostName: String = "Host", useRelay: Boolean = false): String {
        leaveRoom()

        val localIp = getLocalIpAddress()
        val roomId = if (useRelay) {
            "ROOM-" + UUID.randomUUID().toString().take(6).uppercase()
        } else {
            "$localIp:$DEFAULT_PORT"
        }

        val initialParticipants = listOf(RoomParticipant(localParticipantId, hostName, isHost = true))
        _roomState.value = ListenTogetherState(
            roomId = roomId,
            role = RoomRole.HOST,
            hostName = hostName,
            participants = initialParticipants,
            timestampMs = System.currentTimeMillis()
        )

        if (useRelay) {
            connectWebSocketRelay(roomId, isHost = true)
        } else {
            startLocalTcpServer()
        }

        startHostSyncLoop()
        Log.d(TAG, "Started hosting room $roomId (Local IP: $localIp)")
        return roomId
    }

    /** Joins an existing room by IP or Room Code. */
    fun joinRoom(roomAddress: String, participantName: String = "Friend") {
        leaveRoom()

        val isRelayCode = roomAddress.startsWith("ROOM-", ignoreCase = true) || !roomAddress.contains(":")
        val role = RoomRole.PARTICIPANT

        val initialParticipants = listOf(
            RoomParticipant("host", "Host", isHost = true),
            RoomParticipant(localParticipantId, participantName, isHost = false)
        )

        _roomState.value = ListenTogetherState(
            roomId = roomAddress,
            role = role,
            hostName = "Host",
            participants = initialParticipants,
            timestampMs = System.currentTimeMillis()
        )

        if (isRelayCode) {
            connectWebSocketRelay(roomAddress, isHost = false)
        } else {
            val parts = roomAddress.split(":")
            val hostIp = parts[0].trim()
            val port = parts.getOrNull(1)?.toIntOrNull() ?: DEFAULT_PORT
            connectLocalTcpClient(hostIp, port, participantName)
        }

        Log.d(TAG, "Joined room $roomAddress as participant $participantName")
    }

    /** Leaves the current room and stops servers/sockets. */
    fun leaveRoom() {
        syncLoopJob?.cancel()
        syncLoopJob = null

        runCatching { serverSocket?.close() }
        serverSocket = null

        synchronized(clientSockets) {
            clientSockets.forEach { runCatching { it.close() } }
            clientSockets.clear()
        }

        runCatching { clientSocket?.close() }
        clientSocket = null

        runCatching { webSocket?.close(1000, "Left room") }
        webSocket = null

        _roomState.value = ListenTogetherState()
        Log.d(TAG, "Left Listen Together room")
    }

    private fun startLocalTcpServer() {
        scope.launch {
            runCatching {
                serverSocket = ServerSocket(DEFAULT_PORT)
                while (isActive && serverSocket?.isClosed == false) {
                    val socket = serverSocket?.accept() ?: break
                    synchronized(clientSockets) { clientSockets.add(socket) }
                    Log.d(TAG, "Client connected to local room: ${socket.inetAddress}")
                    broadcastCurrentStateToClients()
                }
            }.onFailure {
                Log.w(TAG, "TCP Server error", it)
            }
        }
    }

    private fun connectLocalTcpClient(hostIp: String, port: Int, participantName: String) {
        scope.launch {
            runCatching {
                val socket = Socket(hostIp, port)
                clientSocket = socket
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))

                // Send join handshake
                val writer = PrintWriter(socket.getOutputStream(), true)
                writer.println(JSONObject().apply {
                    put("type", "join")
                    put("id", localParticipantId)
                    put("name", participantName)
                }.toString())

                while (isActive && !socket.isClosed) {
                    val line = reader.readLine() ?: break
                    parseAndApplyIncomingState(line)
                }
            }.onFailure {
                Log.w(TAG, "Failed to connect to local room $hostIp:$port", it)
            }
        }
    }

    private fun connectWebSocketRelay(roomId: String, isHost: Boolean) {
        val request = Request.Builder()
            .url(PUBLIC_RELAY_URL + roomId)
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WebSocket relay connected for room $roomId")
                if (isHost) {
                    broadcastCurrentStateToClients()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                parseAndApplyIncomingState(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket relay failure for room $roomId", t)
            }
        })
    }

    /** Host sync loop that periodically publishes playback state & queue. */
    private fun startHostSyncLoop() {
        syncLoopJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val current = _roomState.value
                if (current.role == RoomRole.HOST) {
                    broadcastCurrentStateToClients()
                }
            }
        }
    }

    /** Collects live state from PlaybackSessionHolder and publishes to connected friends. */
    fun broadcastCurrentStateToClients() {
        val current = _roomState.value
        if (current.role != RoomRole.HOST) return

        val nowPlaying = PlaybackSessionHolder.nowPlaying.value
        val nowVideoId = nowPlaying?.videoId.orEmpty()
        val nowTitle = nowPlaying?.title.orEmpty()
        val nowChannel = nowPlaying?.channelName.orEmpty()
        val nowPos = nowPlaying?.positionMs ?: 0L
        val nowDur = nowPlaying?.durationMs ?: 0L
        val nowPlayingState = nowPlaying?.isPlaying ?: false

        val queueList = queueController.queue

        val json = JSONObject().apply {
            put("type", "sync_state")
            put("roomId", current.roomId)
            put("hostName", current.hostName)
            put("videoId", nowVideoId)
            put("title", nowTitle)
            put("channelName", nowChannel)
            put("positionMs", nowPos)
            put("durationMs", nowDur)
            put("isPlaying", nowPlayingState)
            put("timestampMs", System.currentTimeMillis())

            val queueArray = JSONArray()
            queueList.forEach { item ->
                queueArray.put(JSONObject().apply {
                    put("videoId", item.videoId)
                    put("title", item.title)
                    put("channelName", item.channelName)
                })
            }
            put("queue", queueArray)

            val partArray = JSONArray()
            current.participants.forEach { p ->
                partArray.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("isHost", p.isHost)
                })
            }
            put("participants", partArray)
        }

        val jsonString = json.toString()

        // Send via WebSocket relay if active
        webSocket?.send(jsonString)

        // Send to local TCP clients
        synchronized(clientSockets) {
            val iterator = clientSockets.iterator()
            while (iterator.hasNext()) {
                val socket = iterator.next()
                if (socket.isClosed) {
                    iterator.remove()
                    continue
                }
                runCatching {
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    writer.println(jsonString)
                }.onFailure {
                    iterator.remove()
                    runCatching { socket.close() }
                }
            }
        }
    }

    /** Applies incoming state updates from Host to local player. */
    private fun parseAndApplyIncomingState(jsonText: String) {
        runCatching {
            val json = JSONObject(jsonText)
            val type = json.optString("type")
            if (type == "sync_state") {
                val videoId = json.optString("videoId")
                val title = json.optString("title")
                val channelName = json.optString("channelName")
                val positionMs = json.optLong("positionMs")
                val durationMs = json.optLong("durationMs")
                val isPlaying = json.optBoolean("isPlaying")
                val timestampMs = json.optLong("timestampMs")

                val queueArray = json.optJSONArray("queue") ?: JSONArray()
                val newQueue = mutableListOf<QueueVideoItem>()
                for (i in 0 until queueArray.length()) {
                    val itemObj = queueArray.optJSONObject(i) ?: continue
                    newQueue.add(
                        QueueVideoItem(
                            videoId = itemObj.optString("videoId"),
                            title = itemObj.optString("title"),
                            channelName = itemObj.optString("channelName")
                        )
                    )
                }

                val current = _roomState.value
                _roomState.value = current.copy(
                    videoId = videoId,
                    title = title,
                    channelName = channelName,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    timestampMs = timestampMs,
                    queue = newQueue
                )

                // Sync participant playback if participant
                if (current.role == RoomRole.PARTICIPANT && videoId.isNotBlank()) {
                    scope.launch(Dispatchers.Main) {
                        applyStateToLocalPlayer(videoId, title, channelName, positionMs, durationMs, isPlaying, timestampMs)
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, "Failed to parse sync JSON", it)
        }
    }

    private fun applyStateToLocalPlayer(
        videoId: String,
        title: String,
        channelName: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        timestampMs: Long
    ) {
        val nowPlaying = PlaybackSessionHolder.nowPlaying.value
        val latencyMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val targetPosMs = positionMs + (if (isPlaying) latencyMs else 0L)

        if (nowPlaying?.videoId != videoId) {
            queueController.openVideo(QueueVideoItem(videoId, title, channelName))
            PlaybackSessionHolder.seekTo(targetPosMs)
            PlaybackSessionHolder.setPlaying(isPlaying)
        } else {
            // Check drift threshold (1500ms)
            val currentPos = nowPlaying.positionMs
            val drift = abs(currentPos - targetPosMs)
            if (drift > 1500L) {
                PlaybackSessionHolder.seekTo(targetPosMs)
            }
            if (nowPlaying.isPlaying != isPlaying) {
                PlaybackSessionHolder.setPlaying(isPlaying)
            }
        }
    }
}
