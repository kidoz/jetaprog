package su.kidoz.jetaprog.editor.state

/**
 * How the viewport receives the caret that a caret sync announces.
 *
 * The rules are the scroll types IntelliJ IDEA uses, and its "center" is not the middle of the
 * viewport: a target goes a third of the way down, so the code above it stays in view.
 */
public enum class CaretScroll {
    /**
     * The caret was moved by an edit or made in the text field itself. The viewport stays where it
     * is and only follows a caret that has left it, keeping a line of context around it.
     */
    Keep,

    /**
     * A jump, as to a declaration: the caret's line goes a third of the way down, even when it was
     * already on screen.
     */
    Center,

    /**
     * A step to a target below the caret, as F2. The viewport stays while the target is on screen,
     * with a line above it, at or above the third line; otherwise it goes there.
     */
    Forward,

    /**
     * A step to a target above the caret. The viewport stays while the target is on screen, with a
     * line below it, at or below the third line; otherwise it goes there.
     */
    Backward,
}

/** Share of the viewport kept above the line that [CaretScroll.Center] places. */
private const val CENTER_TOP_DIVISOR = 3

/**
 * Scroll offset that shows the line starting [lineTop] px into the document the way [scroll] says.
 *
 * This is the vertical part of IntelliJ IDEA's `ScrollPositionCalculator` with its default
 * settings. The start of the document bounds the result; the end is left to the scroll state,
 * which knows the document's current height.
 *
 * @param scroll placement to apply to the line
 * @param lineTop top of the caret's line, in px from the top of the document
 * @param lineHeight height of a line, in px
 * @param viewportTop scroll offset the viewport is at
 * @param viewportHeight height of the viewport, in px
 */
public fun caretScrollOffset(
    scroll: CaretScroll,
    lineTop: Int,
    lineHeight: Int,
    viewportTop: Int,
    viewportHeight: Int,
): Int {
    // The line keeps the one above and the one below in view around it.
    val topBound = (lineTop - lineHeight).coerceAtLeast(0)
    val bottomBound = lineTop + 2 * lineHeight
    val viewportBottom = viewportTop + viewportHeight
    val center = centerScrollOffset(lineTop, topBound, lineHeight, viewportHeight)
    val offset =
        when (scroll) {
            CaretScroll.Center -> {
                center
            }

            CaretScroll.Forward -> {
                if (viewportTop > topBound || viewportBottom < bottomBound || viewportTop < center) {
                    center
                } else {
                    viewportTop
                }
            }

            CaretScroll.Backward -> {
                if (viewportTop > topBound || viewportBottom < bottomBound || viewportTop > center) {
                    center
                } else {
                    viewportTop
                }
            }

            CaretScroll.Keep -> {
                when {
                    // Too short to hold the lines around the caret: place it like a jump.
                    bottomBound - topBound > viewportHeight -> center

                    // The line below the caret ends at the bottom edge, the one above starts at the top.
                    viewportBottom < bottomBound -> bottomBound - viewportHeight

                    viewportTop > topBound -> topBound

                    else -> viewportTop
                }
            }
        }
    return offset.coerceAtLeast(0)
}

/**
 * The offset that places [lineTop] the way IntelliJ IDEA centers a target: a third of the way down,
 * where there is room for the line above it. A viewport with no room there gets the real middle.
 */
private fun centerScrollOffset(
    lineTop: Int,
    topBound: Int,
    lineHeight: Int,
    viewportHeight: Int,
): Int {
    val oneThird = lineTop - viewportHeight / CENTER_TOP_DIVISOR
    return if (oneThird < topBound) {
        oneThird
    } else {
        lineTop - maxOf(0, viewportHeight - lineHeight) / 2
    }
}
