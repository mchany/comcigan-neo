package io.github.mchany.comciganneo.comcigan

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.github.mchany.comciganneo.model.ClassSelection
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import java.io.IOException
import java.io.StringReader

internal data class SelectedTimetableJson(
    val metadata: JsonObject,
    val currentClass: JsonArray?,
    val originalClass: JsonArray?,
)

private val timetableMetadataFields = setOf(
    "시작일", "학급수", "분리", "변경알림", "일과시간", "일자자료", "오늘r",
)

internal fun readTimetableJson(
    plaintext: String, codes: ServiceCodes, selection: ClassSelection,
): SelectedTimetableJson {
    val metadataFields = timetableMetadataFields + listOf(codes.teacherField, codes.subjectField, codes.updatedField) +
        codes.textFields?.timetableInputFields().orEmpty()
    // The streaming reader consumes an initial BOM even in strict mode.
    if (!plaintext.startsWith('\uFEFF') && codes.currentField !in metadataFields && codes.originalField !in metadataFields) {
        try {
            return readSelectedTimetable(plaintext, codes, selection, metadataFields)
        } catch (_: IOException) {
            // Use the original reader for JSON syntax it accepts outside the streaming reader's grammar.
        } catch (_: IllegalStateException) {
            // Root or token type errors are also classified by the original reader.
        }
    }
    return SelectedTimetableJson(Json.parseToJsonElement(plaintext).jsonObject, null, null)
}

private fun readSelectedTimetable(
    plaintext: String, codes: ServiceCodes, selection: ClassSelection, metadataFields: Set<String>,
): SelectedTimetableJson = JsonReader(StringReader(plaintext)).use { reader ->
    reader.strictness = Strictness.STRICT
    val metadata = linkedMapOf<String, JsonElement>()
    var current: JsonArray? = null
    var original: JsonArray? = null
    reader.beginObject()
    while (reader.hasNext()) {
        val name = reader.nextName()
        when {
            name == codes.currentField || name == codes.originalField -> {
                val selected = reader.readClass(selection)
                if (name == codes.currentField) current = selected
                if (name == codes.originalField) original = selected
            }
            name in metadataFields -> metadata[name] = reader.readElement()
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    if (reader.peek() != JsonToken.END_DOCUMENT) throw IOException("Expected the end of the timetable JSON")
    SelectedTimetableJson(JsonObject(metadata), current, original)
}

private fun JsonReader.readClass(selection: ClassSelection): JsonArray? {
    var selected: JsonArray? = null
    visitAt(selection.grade) {
        visitAt(selection.classNumber) {
            selected = if (peek() == JsonToken.BEGIN_ARRAY) readElement() as JsonArray else {
                skipValue()
                null
            }
        }
    }
    return selected
}

private inline fun JsonReader.visitAt(index: Int, visit: JsonReader.() -> Unit) {
    if (peek() != JsonToken.BEGIN_ARRAY) {
        skipValue()
        return
    }
    beginArray()
    var position = 0
    while (hasNext()) {
        if (position == index) visit() else skipValue()
        position++
    }
    endArray()
}

@OptIn(ExperimentalSerializationApi::class)
private fun JsonReader.readElement(depth: Int = 0): JsonElement {
    if (depth == 128) throw IOException("Nested timetable value")
    return when (peek()) {
        JsonToken.BEGIN_ARRAY -> JsonArray(buildList {
            beginArray()
            while (hasNext()) add(readElement(depth + 1))
            endArray()
        })
        JsonToken.BEGIN_OBJECT -> JsonObject(linkedMapOf<String, JsonElement>().apply {
            beginObject()
            while (hasNext()) put(nextName(), readElement(depth + 1))
            endObject()
        })
        JsonToken.STRING -> JsonPrimitive(nextString())
        JsonToken.NUMBER -> JsonUnquotedLiteral(nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(nextBoolean())
        JsonToken.NULL -> {
            nextNull()
            JsonNull
        }
        else -> throw IOException("Expected a timetable JSON value")
    }
}
