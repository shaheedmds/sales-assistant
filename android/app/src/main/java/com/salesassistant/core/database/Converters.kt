package com.salesassistant.core.database

import androidx.room.TypeConverter
import com.salesassistant.domain.model.TranscriptSegment
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class Converters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter fun stringListToJson(v: List<String>?): String = json.encodeToString(ListSerializer(String.serializer()), v.orEmpty())
    @TypeConverter fun jsonToStringList(v: String?): List<String> = if (v.isNullOrBlank()) emptyList() else json.decodeFromString(ListSerializer(String.serializer()), v)

    @TypeConverter fun intListToJson(v: List<Int>?): String = json.encodeToString(ListSerializer(Int.serializer()), v.orEmpty())
    @TypeConverter fun jsonToIntList(v: String?): List<Int> = if (v.isNullOrBlank()) emptyList() else json.decodeFromString(ListSerializer(Int.serializer()), v)

    @TypeConverter fun segmentsToJson(v: List<TranscriptSegment>?): String = json.encodeToString(ListSerializer(TranscriptSegment.serializer()), v.orEmpty())
    @TypeConverter fun jsonToSegments(v: String?): List<TranscriptSegment> = if (v.isNullOrBlank()) emptyList() else json.decodeFromString(ListSerializer(TranscriptSegment.serializer()), v)

    @TypeConverter fun mapToJson(v: Map<String, String>?): String = json.encodeToString(MapSerializer(String.serializer(), String.serializer()), v.orEmpty())
    @TypeConverter fun jsonToMap(v: String?): Map<String, String> = if (v.isNullOrBlank()) emptyMap() else json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), v)
}
