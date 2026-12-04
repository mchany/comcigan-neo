package io.github.mchany.comciganneo.comcigan

import io.github.mchany.comciganneo.model.ClassSelection
import io.github.mchany.comciganneo.model.School
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*

class TimetableJsonReaderTest {
    private val codes = ComciganParser.serviceCodes(TokenFixtures.page())
    private val selection = ClassSelection(School(29318, "테스트고", "대전"), 2, 2)
    private val prefix = """{"시작일":"2026-11-09","학급수":[2,2,2],"자료11":["","교사1","교사2"],"자료12":["","국어","수학"],"""
    private val current = """[[],[[],[1,[1,1001]],[1,[1,1001]]],[[],[1,[1,1001]],[1,[1,2002]]]]"""
    private val original = """[[],[],[[],[1], [1,[1,1001]]]]"""

    private fun document(currentField: String = current, laterFields: String = "") =
        prefix + """"자료14":$currentField,"자료15":$original$laterFields}"""

    private fun timetable(json: String) =
        ComciganParser.timetable(TokenFixtures.encrypt(json), codes, selection, 123)

    @Test fun `builds only the selected current and original arrays`() {
        val parsed = readTimetableJson(document(laterFields = ""","unused":[[[123]]], "일과시간":["8:30"]"""), codes, selection)
        assertEquals(Json.parseToJsonElement("[1,[1,2002]]").jsonArray, parsed.currentClass)
        assertEquals(Json.parseToJsonElement("[1,[1,1001]]").jsonArray, parsed.originalClass)
        assertEquals(Json.parseToJsonElement(prefix.dropLast(1) + ""","일과시간":["8:30"]}""").jsonObject, parsed.metadata)
    }

    @Test fun `preserves final duplicate value and converts the selected class`() {
        val duplicated = document(currentField = "null", laterFields = ""","자료14":$current""")
        val snapshot = timetable(duplicated)
        assertEquals(timetable(document()), snapshot)
        val slot = snapshot.slots.single()
        assertEquals("수학", slot.current?.subject)
        assertEquals("교사2", slot.current?.teacher)
        assertEquals("국어", slot.original?.subject)
        assertTrue(slot.changed)
        assertEquals(StructureSource.PARSE,
            assertFailsWith<StructureChanged> { timetable(document(laterFields = ""","자료14":null""")) }.source)
    }

    @Test fun `validates skipped arrays and rejects trailing values`() {
        val invalid = listOf(
            document(currentField = current.replaceFirst("[1,[1,1001]]", "[1,[1 1001]]")),
            document(laterFields = ""","ignored":[1,]"""),
            document(laterFields = ""","ignored":"\q""""),
            document() + " {}",
        )
        for (json in invalid) {
            assertEquals(StructureSource.PARSE, assertFailsWith<StructureChanged> { timetable(json) }.source)
        }
    }

    @Test fun `class conversion follows the unpublished and selection checks`() {
        assertFailsWith<TimetableUnavailable> { timetable("""{"자료14":null}""") }
        val missing = document(currentField = "[[],[],[[]]]")
        assertEquals(StructureSource.PARSE, assertFailsWith<StructureChanged> { timetable(missing) }.source)
        val invalidClass = document(currentField = "null").replace("[2,2,2]", "[2,2,1]")
        assertContains(assertFailsWith<StructureChanged> { timetable(invalidClass) }.message.orEmpty(), "선택한 학급")
    }

    @Test fun `encrypted plaintext keeps the legacy leading BOM error`() {
        for (json in listOf("\uFEFF{}", "\uFEFF" + document())) {
            assertFailsWith<IllegalArgumentException> { Json.parseToJsonElement(json).jsonObject }
            assertEquals(StructureSource.PARSE, assertFailsWith<StructureChanged> { timetable(json) }.source)
        }
    }

    @Test fun `falls back for values accepted only by the legacy reader`() {
        val json = document(laterFields = ""","ignored":legacyValue""")
        assertEquals("legacyValue", Json.parseToJsonElement(json).jsonObject["ignored"]?.jsonPrimitive?.content)
        assertEquals(timetable(document()), timetable(json))
    }
}
