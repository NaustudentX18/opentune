package app.opentune.studio.session

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UndoStackTest {

    @Test
    fun `push undo redo sequence`() {
        val stack = UndoStack<String>()
        assertThat(stack.canUndo).isFalse()
        assertThat(stack.canRedo).isFalse()
        stack.push("a")
        stack.push("b")
        assertThat(stack.canUndo).isTrue()
        assertThat(stack.undo("c")).isEqualTo("b")
        assertThat(stack.canRedo).isTrue()
        assertThat(stack.redo("b")).isEqualTo("c")
        assertThat(stack.undo("c")).isEqualTo("b")
        assertThat(stack.undo("b")).isEqualTo("a")
        assertThat(stack.canUndo).isFalse()
        assertThat(stack.canRedo).isTrue()
    }

    @Test
    fun `new push clears redo`() {
        val stack = UndoStack<Int>()
        stack.push(1)
        stack.push(2)
        assertThat(stack.undo(3)).isEqualTo(2)
        assertThat(stack.canRedo).isTrue()
        stack.push(4)
        assertThat(stack.canRedo).isFalse()
        assertThat(stack.redo(4)).isNull()
        assertThat(stack.undo(9)).isEqualTo(4)
        assertThat(stack.undo(4)).isEqualTo(1)
        assertThat(stack.undo(1)).isNull()
    }

    @Test
    fun `maxDepth drops oldest`() {
        val stack = UndoStack<Int>(maxDepth = 2)
        stack.push(1)
        stack.push(2)
        stack.push(3)
        assertThat(stack.undo(4)).isEqualTo(3)
        assertThat(stack.undo(3)).isEqualTo(2)
        assertThat(stack.undo(2)).isNull()
        assertThat(stack.canUndo).isFalse()
    }

    @Test
    fun `clear empties both directions`() {
        val stack = UndoStack<String>()
        stack.push("a")
        assertThat(stack.undo("b")).isEqualTo("a")
        stack.clear()
        assertThat(stack.canUndo).isFalse()
        assertThat(stack.canRedo).isFalse()
        assertThat(stack.undo("x")).isNull()
        assertThat(stack.redo("x")).isNull()
    }

    @Test
    fun `undo and redo on empty return null`() {
        val stack = UndoStack<String>()
        assertThat(stack.undo("cur")).isNull()
        assertThat(stack.redo("cur")).isNull()
        assertThat(stack.canUndo).isFalse()
        assertThat(stack.canRedo).isFalse()
    }
}
