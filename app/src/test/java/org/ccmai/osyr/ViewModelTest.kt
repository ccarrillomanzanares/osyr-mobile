package org.ccmai.osyr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewModelTest {
    private val document = """{"app":"notes","request":{"call":"show","args":{"note":"a"}},"view":{"kind":"document",
        "title":"First","status":"changed today","parts":[
        {"ref":"1","text":"# H","blocks":[{"k":"heading","text":"H"}]},
        {"ref":"2","text":"x","blocks":[{"k":"item","depth":0,"marker":"-","text":"one"},
          {"k":"code","lines":["a","b"]},{"k":"table","rows":[["h1","h2"],["a","b"]],"header":true},{"k":"rule"}]}]}}"""

    @Test fun parsesDocumentWithRefsAndBlocks() {
        val r = ViewParser.parse(document) as ViewResult.Show
        assertEquals("notes", r.app)
        assertEquals("First", r.doc.title)
        assertEquals(listOf("1", "2"), r.doc.parts.map { it.ref })
        assertEquals(listOf("item", "code", "table", "rule"), r.doc.parts[1].blocks.map { it.kind })
        assertEquals(listOf("a", "b"), r.doc.parts[1].blocks[1].lines)
        assertTrue(r.doc.parts[1].blocks[2].header)
        assertTrue(r.doc.request.contains("\"show\""))
    }

    @Test fun parsesList() {
        val r = ViewParser.parse("""{"app":"notes","request":{"call":"browse","args":{}},"view":{"kind":"list","title":"Notes",
            "items":[{"ref":"1","text":"A","detail":"d","choose":{"call":"show","args":{}}},{"ref":"2","text":"B"}]}}""")
            as ViewResult.Show
        assertEquals(listOf(true, false), r.doc.rows.map { it.canChoose })
        assertEquals("d", r.doc.rows[0].detail)
        assertEquals("", r.doc.rows[1].detail)
    }

    @Test fun closeMessageAndInvalid() {
        assertEquals(ViewResult.Closed("notes"), ViewParser.parse("""{"app":"notes","close":true}"""))
        assertEquals(ViewResult.Message("notes", "No."), ViewParser.parse("""{"app":"notes","message":"No."}"""))
        assertTrue(ViewParser.parse("nonsense", "notes") is ViewResult.Invalid)
    }

    @Test fun stringsAreCleaned() {
        val r = ViewParser.parse("""{"app":"notes","view":{"kind":"list","title":"a‮b","items":[]}}""") as ViewResult.Show
        assertEquals("ab", r.doc.title)
    }

    @Test fun titleDefaultsToTheApp() {
        val r = ViewParser.parse("""{"app":"agenda","view":{"kind":"list","items":[]}}""") as ViewResult.Show
        assertEquals("agenda", r.doc.title)
    }

    @Test fun requestFileNames() {
        assertEquals("notes", ViewFiles.appOf("view-notes.json"))
        assertNull(ViewFiles.appOf("view-notes.lock"))
        assertNull(ViewFiles.appOf("view-notes.json.123.tmp"))
        assertNull(ViewFiles.appOf(null))
    }

    @Test fun tableAsText() {
        assertEquals("h1 | h2\n---+---\na  | b", tableText(listOf(listOf("h1", "h2"), listOf("a", "b")), true))
    }

    @Test fun viewCommandIsAJsonListWithTheAppPlaceholder() {
        val cmd = PythonRuntime.viewCommand(java.io.File("/x/osyr"))
        val a = org.json.JSONArray(cmd)
        assertEquals("python3", a.getString(0))
        assertEquals("/x/osyr/phone_view.py", a.getString(1))
        assertEquals("hold", a.getString(2))
        assertEquals("{app}", a.getString(3))
    }
}
