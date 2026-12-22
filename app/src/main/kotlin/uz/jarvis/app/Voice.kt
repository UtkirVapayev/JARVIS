package uz.jarvis.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import uz.jarvis.core.Net
import uz.jarvis.core.VoicePrint
import uz.jarvis.core.WakeDetector
import uz.jarvis.core.WakeHead
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Telefonning o'zida ishlaydigan modellar. Internet kerak emas, ovoz hech qayerga ketmaydi. */
class Voice(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val open = ArrayList<OrtSession>()
    private val assets = context.assets

    val detector: WakeDetector
    val print: VoicePrint

    init {
        try {
            detector = WakeDetector(net("mel.onnx"), net("embed.onnx"), WakeHead.load(bytes("wake.bin")), WAKE)
            print = VoicePrint(net("speaker.onnx"))
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun bytes(name: String) = assets.open("voice/$name").use { it.readBytes() }

    private fun net(name: String): Net {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
        }
        val s = env.createSession(bytes(name), options)
        open += s
        val input = s.inputNames.first()
        return Net { data, shape ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { t ->
                s.run(mapOf(input to t)).use { r ->
                    val b = (r.get(0) as OnnxTensor).floatBuffer
                    FloatArray(b.remaining()).also(b::get)
                }
            }
        }
    }

    override fun close() {
        open.forEach { runCatching { it.close() } }
        open.clear()
    }

    companion object {
        const val WAKE = 2f
        const val WAKE_MIN = 0f

        fun pack(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach(b::putFloat) }.array()

        fun unpack(b: ByteArray): FloatArray {
            val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(b.size / 4) { f.float }
        }

        fun shorts(b: ByteArray): ShortArray = ShortArray(b.size / 2) { ((b[2 * it].toInt() and 255) or (b[2 * it + 1].toInt() shl 8)).toShort() }

        fun bytes(s: ShortArray): ByteArray = ByteArray(s.size * 2) { (if (it % 2 == 0) s[it / 2].toInt() else s[it / 2].toInt() shr 8).toByte() }
    }
}
