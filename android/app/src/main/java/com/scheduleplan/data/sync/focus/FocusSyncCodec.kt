package com.scheduleplan.data.sync.focus

import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID

/** One codec owns both the hashed records and the exact RequestBody; no converter round-trip. */
object FocusSyncCodec {
    const val CONTRACT = "focus-session-sync.v1"
    const val VERSION = "focus-compact.v1"
    const val MAX_BODY_BYTES = 128 * 1024
    private val utc = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    fun timestamp(millis: Long): String = utc.format(Instant.ofEpochMilli(millis))
    fun millis(value: String): Long {
        require(Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z").matches(value))
        return Instant.parse(value).toEpochMilli()
    }
    fun identity(value: String) { require(UUID.fromString(value).toString() == value) }
    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun json(value: Any?): String = when (value) {
        null -> "null"
        is FocusWireValue -> objectJson(value.fields())
        is String -> quote(value)
        is Boolean, is Int, is Long -> value.toString()
        is Double -> { require(value.isFinite()); value.toString() }
        is List<*> -> value.joinToString(",", "[", "]") { json(it) }
        else -> throw IllegalArgumentException("Unsupported wire value")
    }
    fun objectJson(fields: List<Pair<String, Any?>>): String {
        require(fields.map { it.first }.distinct().size == fields.size)
        return fields.joinToString(",", "{", "}") { (key, value) -> quote(key) + ":" + json(value) }
    }
    private fun quote(value: String): String = buildString {
        append('"')
        value.forEachIndexed { index, char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    require(!char.isHighSurrogate() || value.getOrNull(index + 1)?.isLowSurrogate() == true)
                    require(!char.isLowSurrogate() || value.getOrNull(index - 1)?.isHighSurrogate() == true)
                    if (char.code < 32) append("\\u%04x".format(char.code)) else append(char)
                }
            }
        }
        append('"')
    }

    fun chunks(clientId: String, revision: String, type: FocusDataType,
        records: List<FocusWireValue>, maxBytes: Int = MAX_BODY_BYTES): List<FocusChunkPayload> {
        identity(clientId); millis(revision)
        require(maxBytes in 512..MAX_BODY_BYTES)
        if (records.isEmpty()) return emptyList()
        return encodedChunks(clientId, revision, type, records.map(::json), maxBytes)
    }
    fun rechunk(clientId: String, revision: String, type: FocusDataType,
        arrays: List<String>, maxBytes: Int): List<FocusChunkPayload> = encodedChunks(clientId, revision, type,
            arrays.flatMap { com.google.gson.JsonParser.parseString(it).asJsonArray.map { record -> record.toString() } }, maxBytes)

    fun reindex(clientId: String, revision: String, chunks: List<FocusChunkPayload>): List<FocusChunkPayload> =
        chunks.mapIndexed { index, chunk -> chunk.copy(chunkIndex = index, totalChunks = chunks.size,
            body = body(clientId, revision, chunk.dataType, index, chunks.size, chunk.recordCount,
                chunk.recordsSha256, chunk.recordsJson)) }

    private fun encodedChunks(clientId: String, revision: String, type: FocusDataType,
        encoded: List<String>, maxBytes: Int): List<FocusChunkPayload> {
        require(maxBytes in 512..MAX_BODY_BYTES)
        val groups = mutableListOf<List<String>>()
        var group = mutableListOf<String>()
        // Reserve worst-case index/total digits before fixing the layout.
        val overhead = body(clientId, revision, type, Int.MAX_VALUE - 1, Int.MAX_VALUE,
            250, "0".repeat(64), "[]").toByteArray(Charsets.UTF_8).size
        var size = overhead
        for (record in encoded) {
            val added = record.toByteArray(Charsets.UTF_8).size + if (group.isEmpty()) 0 else 1
            if (group.size == 250 || size + added > maxBytes) {
                if (group.isEmpty()) throw FocusSyncFailure("LOCAL_PAYLOAD_TOO_LARGE")
                groups += group.toList(); group = mutableListOf(); size = overhead
            }
            val bytes = record.toByteArray(Charsets.UTF_8).size + if (group.isEmpty()) 0 else 1
            if (size + bytes > maxBytes) throw FocusSyncFailure("LOCAL_PAYLOAD_TOO_LARGE")
            group += record; size += bytes
        }
        if (group.isNotEmpty()) groups += group
        return groups.mapIndexed { index, values ->
            val array = values.joinToString(",", "[", "]")
            val digest = sha256(array)
            val body = body(clientId, revision, type, index, groups.size, values.size, digest, array)
            check(body.toByteArray(Charsets.UTF_8).size <= maxBytes)
            FocusChunkPayload(type, index, groups.size, values.size, digest, array, body)
        }
    }
    private fun body(id: String, revision: String, type: FocusDataType, index: Int,
        total: Int, count: Int, digest: String, records: String): String {
        val header = objectJson(listOf("contractVersion" to CONTRACT, "clientSessionId" to id,
            "clientUpdatedAt" to revision, "dataType" to type.name, "chunkIndex" to index,
            "totalChunks" to total, "recordCount" to count, "recordsSha256" to digest))
        return header.dropLast(1) + ",\"records\":" + records + "}"
    }
}
