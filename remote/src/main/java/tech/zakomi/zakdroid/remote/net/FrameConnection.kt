package tech.zakomi.zakdroid.remote.net

import tech.zakomi.zakdroid.remote.protocol.Frame
import tech.zakomi.zakdroid.remote.protocol.FrameCodec
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * One framed connection: a reader thread delivering frames to [onFrame], and a writer thread
 * so that [send] never blocks the caller (the main thread). If more than [maxQueuedBytes] wait
 * to be sent (the network is much slower than the program's output), the connection closes
 * instead of buffering without bound.
 */
class FrameConnection(
    private val socket: Socket,
    private val name: String,
    private val onFrame: (Frame) -> Unit,
    private val onClosed: (Throwable?) -> Unit,
    private val maxQueuedBytes: Long = 4L * 1024 * 1024,
) {
    private val queue = LinkedBlockingQueue<Frame>()
    private val queuedBytes = AtomicLong()
    private val closed = AtomicBoolean(false)
    private val closeFrame = Frame(tech.zakomi.zakdroid.remote.protocol.FrameType.PING) // sentinel instance

    /** The peer's IP address. */
    val remoteHost: String? get() = socket.inetAddress?.hostAddress

    fun start() {
        Thread({ readLoop() }, "zd-remote-read-$name").apply { isDaemon = true }.start()
        Thread({ writeLoop() }, "zd-remote-write-$name").apply { isDaemon = true }.start()
    }

    val isOpen: Boolean get() = !closed.get()

    fun send(frame: Frame) {
        if (closed.get()) return
        if (queuedBytes.addAndGet(frame.payload.size.toLong()) > maxQueuedBytes) {
            close(java.io.IOException("send queue overflow"))
            return
        }
        queue.offer(frame)
    }

    /** Sends [frame] (if possible), then closes. */
    fun sendAndClose(frame: Frame) {
        send(frame)
        if (closed.get()) return
        queue.offer(closeFrame)
    }

    fun close(cause: Throwable? = null) {
        if (!closed.compareAndSet(false, true)) return
        queue.clear()
        queue.offer(closeFrame)
        runCatching { socket.close() }
        onClosed(cause)
    }

    private fun readLoop() {
        try {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            while (!closed.get()) onFrame(FrameCodec.read(input))
        } catch (e: Throwable) {
            close(e)
        }
    }

    private fun writeLoop() {
        try {
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            while (true) {
                val frame = queue.poll(30, TimeUnit.SECONDS) ?: continue
                if (frame === closeFrame) {
                    out.flush()
                    break
                }
                queuedBytes.addAndGet(-frame.payload.size.toLong())
                FrameCodec.write(out, frame)
                if (queue.isEmpty()) out.flush()
            }
        } catch (e: Throwable) {
            close(e)
            return
        }
        close(null)
    }
}
