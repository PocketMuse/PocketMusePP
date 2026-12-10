package pocketmuse.harness.cli

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ExperimentSelectionTest {
    private val rows = listOf("a","b","a").mapIndexed { i, group -> buildJsonObject {
        put("id","x$i")
        put("conversation",group)
    } }

    @Test fun sequentialSelectionRequiresPrecedingTurnsButOtherGroupsAreIndependent() {
        assertThrows(IllegalArgumentException::class.java) { selectCases(rows,"x2",true) }
        assertEquals(listOf(rows[1]), selectCases(rows,"x1",true))
        assertEquals(listOf(rows[0],rows[2]), selectCases(rows,"x2,x0",true))
        assertEquals(listOf(rows[2]),selectCases(rows,"x2",false))
    }

    @Test fun rejectsUnknownOrRepeatedIds() {
        for (ids in listOf("x","x0,x0")) {
            assertThrows(IllegalArgumentException::class.java) { selectCases(rows,ids,false) }
        }
    }
}
