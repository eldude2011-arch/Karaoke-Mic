package ro.karaoke.mic

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue

/**
 * Înregistrează vocea (după efecte) într-un fișier WAV în Muzică/KaraokeMic.
 * Scrierea pe disc se face pe un fir separat, ca firul audio să nu aștepte niciodată.
 */
class WavRecorder private constructor(
    private val ctx: Context,
    private val uri: Uri,
    private val pfd: ParcelFileDescriptor,
    private val sampleRate: Int,
    val name: String,
) {
    private val queue = LinkedBlockingQueue<ShortArray>()
    private val stopMark = ShortArray(0)
    private var dataBytes = 0L
    private val out = FileOutputStream(pfd.fileDescriptor)
    private val writer = Thread({ writeLoop() }, "wav-writer")

    init {
        out.write(header(0))
        writer.start()
    }

    /** Apelat de firul audio: doar copiază blocul în coadă. */
    fun push(buf: ShortArray, n: Int) {
        if (queue.size < 2000) queue.offer(buf.copyOf(n))
    }

    /** Termină fișierul (în fundal). */
    fun finish() { queue.offer(stopMark) }

    private fun writeLoop() {
        val bb = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN)
        try {
            while (true) {
                val b = queue.take()
                if (b === stopMark) break
                bb.clear()
                for (s in b) {
                    if (bb.remaining() < 2) { out.write(bb.array(), 0, bb.position()); bb.clear() }
                    bb.putShort(s)
                }
                out.write(bb.array(), 0, bb.position())
                dataBytes += b.size * 2L
            }
            out.flush()
            out.channel.write(ByteBuffer.wrap(header(dataBytes)), 0)
        } catch (_: Exception) {
        } finally {
            try { out.close() } catch (_: Exception) {}
            try { pfd.close() } catch (_: Exception) {}
            try {
                val v = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                ctx.contentResolver.update(uri, v, null, null)
            } catch (_: Exception) {}
        }
    }

    private fun header(data: Long): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + data).toInt())
        b.put("WAVE".toByteArray()); b.put("fmt ".toByteArray())
        b.putInt(16); b.putShort(1); b.putShort(1)          // PCM, mono
        b.putInt(sampleRate); b.putInt(sampleRate * 2)
        b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(data.toInt())
        return b.array()
    }

    companion object {
        fun start(ctx: Context, sampleRate: Int): WavRecorder? = try {
            val name = "Karaoke_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".wav"
            val v = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/KaraokeMic")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "rw")!!
            WavRecorder(ctx, uri, pfd, sampleRate, name)
        } catch (_: Exception) {
            null
        }
    }
}
