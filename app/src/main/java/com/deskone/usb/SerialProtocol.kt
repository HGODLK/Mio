package com.deskone.usb

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/** 只接受串口桥使用的 8N1、无流控。拒绝无法实现的参数，不能向烧录器谎报成功。 */
internal class SerialProtocol(
    private val output: OutputStream,
    private val write: (ByteArray) -> Unit,
    private val configure: (Int) -> Int,
    private val control: (Int) -> Boolean,
    private val purge: (Int) -> Unit,
) {
    @Synchronized fun receive(data: ByteArray, length: Int) {
        var start = 0
        for (i in 0 until length) if (data[i].toInt() == -1) {
            output.write(data, start, i - start + 1)
            output.write(255)
            start = i + 1
        }
        output.write(data, start, length - start)
        output.flush()
    }

    @Synchronized private fun option(verb: Int, option: Int) {
        val accept = option in listOf(0, 3, 44) || option == 1 && verb == 253
        val response = when (verb) {
            251 -> if (accept) 253 else 254
            253 -> if (accept) 251 else 252
            else -> return
        }
        output.write(byteArrayOf(-1, response.toByte(), option.toByte()))
        output.flush()
    }

    private fun command(bytes: ByteArray) {
        if (bytes.size < 3 || bytes[0].toInt() != 44) return
        val cmd = bytes[1].toInt()
        val value = bytes[2].toInt() and 255
        val reply = when (cmd) {
            1 -> {
                if (bytes.size != 6) return
                val baud = ByteBuffer.wrap(bytes, 2, 4).int
                ByteBuffer.allocate(4).putInt(configure(baud)).array()
            }
            2 -> byteArrayOf(8)
            3, 4 -> byteArrayOf(1)
            5 -> byteArrayOf(if (control(value)) value.toByte() else 0)
            10, 11 -> byteArrayOf(0)
            12 -> {
                if (value !in 1..3) return
                purge(value)
                byteArrayOf(value.toByte())
            }
            else -> return
        }
        synchronized(this) {
            output.write(byteArrayOf(-1, -6, 44, (100 + cmd).toByte()))
            receive(reply, reply.size)
            output.write(byteArrayOf(-1, -16))
            output.flush()
        }
    }

    fun serve(stream: InputStream) {
        val input = stream.buffered()
        val data = ByteArrayOutputStream()
        fun flush() {
            if (data.size() > 0) {
                write(data.toByteArray())
                data.reset()
            }
        }
        // 主动协商双向二进制，保持固件中的 0xff 原样。
        output.write(byteArrayOf(-1, -3, 0, -1, -5, 0))
        output.flush()
        var binaryDo = true
        var binaryWill = true
        while (true) {
            when (val b = input.read()) {
                -1 -> { flush(); return }
                255 -> when (val verb = input.read()) {
                    255 -> data.write(255)
                    in 251..254 -> {
                        flush()
                        val key = input.read()
                        when {
                            key == 0 && verb == 251 && binaryWill -> binaryWill = false
                            key == 0 && verb == 253 && binaryDo -> binaryDo = false
                            else -> option(verb, key)
                        }
                    }
                    250 -> {
                        flush()
                        val fields = ByteArrayOutputStream()
                        while (fields.size() <= 64) {
                            val n = input.read()
                            if (n < 0) return
                            if (n == 255) {
                                when (input.read()) {
                                    240 -> break
                                    255 -> Unit
                                    else -> return
                                }
                            }
                            fields.write(n)
                        }
                        if (fields.size() > 64) return
                        command(fields.toByteArray())
                    }
                }
                else -> data.write(b)
            }
            if (data.size() >= 4096 || input.available() == 0) flush()
        }
    }
}
