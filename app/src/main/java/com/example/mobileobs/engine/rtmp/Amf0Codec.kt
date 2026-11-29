package com.example.mobileobs.engine.rtmp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin AMF0 encoder & decoder for RTMP 1.0 command and metadata messages.
 */
object Amf0Codec {
    private const val TYPE_NUMBER = 0x00
    private const val TYPE_BOOLEAN = 0x01
    private const val TYPE_STRING = 0x02
    private const val TYPE_OBJECT = 0x03
    private const val TYPE_NULL = 0x05
    private const val TYPE_UNDEFINED = 0x06
    private const val TYPE_ECMA_ARRAY = 0x08
    private const val TYPE_OBJECT_END = 0x09
    private const val TYPE_STRICT_ARRAY = 0x0A
    private const val TYPE_LONG_STRING = 0x0C

    fun encodeValues(vararg values: Any?): ByteArray {
        val baos = ByteArrayOutputStream(256)
        val out = DataOutputStream(baos)
        for (value in values) {
            writeValue(out, value)
        }
        out.flush()
        return baos.toByteArray()
    }

    fun writeEcmaArray(map: Map<String, Any?>): ByteArray {
        val baos = ByteArrayOutputStream(256)
        val out = DataOutputStream(baos)
        out.writeByte(TYPE_ECMA_ARRAY)
        out.writeInt(map.size)
        for ((k, v) in map) {
            writeUtf8Key(out, k)
            writeValue(out, v)
        }
        out.writeShort(0)
        out.writeByte(TYPE_OBJECT_END)
        out.flush()
        return baos.toByteArray()
    }

    private fun writeValue(out: DataOutputStream, value: Any?) {
        when (value) {
            null -> out.writeByte(TYPE_NULL)
            is Number -> {
                out.writeByte(TYPE_NUMBER)
                out.writeDouble(value.toDouble())
            }
            is Boolean -> {
                out.writeByte(TYPE_BOOLEAN)
                out.writeByte(if (value) 1 else 0)
            }
            is String -> {
                val bytes = value.toByteArray(StandardCharsets.UTF_8)
                if (bytes.size <= 0xFFFF) {
                    out.writeByte(TYPE_STRING)
                    out.writeShort(bytes.size)
                    out.write(bytes)
                } else {
                    out.writeByte(TYPE_LONG_STRING)
                    out.writeInt(bytes.size)
                    out.write(bytes)
                }
            }
            is Map<*, *> -> {
                out.writeByte(TYPE_OBJECT)
                for ((k, v) in value) {
                    writeUtf8Key(out, k.toString())
                    writeValue(out, v)
                }
                out.writeShort(0)
                out.writeByte(TYPE_OBJECT_END)
            }
            is EcmaMap -> {
                out.writeByte(TYPE_ECMA_ARRAY)
                out.writeInt(value.entries.size)
                for ((k, v) in value.entries) {
                    writeUtf8Key(out, k)
                    writeValue(out, v)
                }
                out.writeShort(0)
                out.writeByte(TYPE_OBJECT_END)
            }
            is List<*> -> {
                out.writeByte(TYPE_STRICT_ARRAY)
                out.writeInt(value.size)
                for (item in value) {
                    writeValue(out, item)
                }
            }
            else -> writeValue(out, value.toString())
        }
    }

    private fun writeUtf8Key(out: DataOutputStream, key: String) {
        val bytes = key.toByteArray(StandardCharsets.UTF_8)
        out.writeShort(bytes.size)
        out.write(bytes)
    }

    fun decodeAll(bytes: ByteArray): List<Any?> {
        val result = mutableListOf<Any?>()
        val bais = ByteArrayInputStream(bytes)
        val input = DataInputStream(bais)
        while (bais.available() > 0) {
            val v = readValue(input) ?: break
            result.add(if (v === NULL_SENTINEL) null else v)
        }
        return result
    }

    private val NULL_SENTINEL = Any()

    private fun readValue(input: DataInputStream): Any? {
        val marker = input.read()
        if (marker == -1) return null
        return when (marker) {
            TYPE_NUMBER -> input.readDouble()
            TYPE_BOOLEAN -> input.readUnsignedByte() != 0
            TYPE_STRING -> readString(input)
            TYPE_LONG_STRING -> {
                val len = input.readInt()
                val buf = ByteArray(len.coerceIn(0, 1_048_576))
                input.readFully(buf)
                String(buf, StandardCharsets.UTF_8)
            }
            TYPE_NULL, TYPE_UNDEFINED -> NULL_SENTINEL
            TYPE_OBJECT -> readObject(input)
            TYPE_ECMA_ARRAY -> {
                input.readInt() // approximate count
                readObject(input)
            }
            TYPE_STRICT_ARRAY -> {
                val count = input.readInt().coerceIn(0, 4096)
                val list = ArrayList<Any?>(count)
                repeat(count) {
                    val v = readValue(input)
                    list.add(if (v === NULL_SENTINEL) null else v)
                }
                list
            }
            else -> null
        }
    }

    private fun readString(input: DataInputStream): String {
        val len = input.readUnsignedShort()
        if (len == 0) return ""
        val buf = ByteArray(len)
        input.readFully(buf)
        return String(buf, StandardCharsets.UTF_8)
    }

    private fun readObject(input: DataInputStream): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        while (true) {
            val keyLen = input.readUnsignedShort()
            if (keyLen == 0) {
                val endMarker = input.read()
                if (endMarker == TYPE_OBJECT_END || endMarker == -1) {
                    break
                }
            }
            val keyBytes = ByteArray(keyLen)
            input.readFully(keyBytes)
            val key = String(keyBytes, StandardCharsets.UTF_8)
            val value = readValue(input) ?: break
            map[key] = if (value === NULL_SENTINEL) null else value
        }
        return map
    }

    data class EcmaMap(val entries: Map<String, Any?>)
}
