package dev.guttermonk.openuv.core.ui

/**
 * How much room each face has, and how much its rows need.
 *
 * Here rather than beside the renderer because it is arithmetic, and because the arithmetic
 * is the part that has repeatedly been wrong. Three attempts to pick a text-size ceiling by
 * reasoning about it — from line heights, from the cell size the launcher reports, from the
 * system font scale — were wrong in both directions, first permitting overflow and then
 * forbidding a quarter of a cell that was free. In `:core` the claim
 * ["every legal row set fits"][FaceGeometryTest] is a test rather than a hope.
 */
/**
 * What the headline is: the reading alone, the reading beside its peak, or the two
 * stacked as a fraction.
 *
 * It changes the headline's height by a third, so the fitting has to know which one it
 * will be. A boolean said whether it stacked but not whether there was a peak at all,
 * which left the solo case — the tallest of the three — indistinguishable from the pair.
 */
enum class HeadlineShape { SOLO, PAIRED, STACKED }

object FaceGeometry {

    /**
     * Line heights at 100%, in dp. Text occupies roughly 1.25x its point size once leading
     * is counted.
     *
     * The small faces deliberately keep their number closer in size to the lines beneath it
     * than they once did. A 32sp number over 11sp and 9sp lines meant the caption was a
     * third the size of what it captioned, so raising the overall scale fed the number
     * first and left the readable content behind.
     */
    private val MINI_LINES = mapOf(
        WidgetRows.Row.NUMBER to 36f,
        WidgetRows.Row.BAND to 14f,
        WidgetRows.Row.WINDOW to 18f,
        WidgetRows.Row.AVERAGE to 15f,
    )

    /**
     * The large face. Band shares the number's row and peak/average share the window line,
     * so neither adds height of its own.
     */
    // The reading is not among these — its height depends on its shape, so it is a term
    // of its own. See [headlineDp].
    //
    // Each carries the 3dp separator drawn above it as well as its own text, so the count
    // stays right however many blocks are visible. Holding the separators in the padding
    // meant one fixed figure standing in for a variable number of them, and it went stale
    // as soon as the face began laying its blocks out in the user's order.
    //
    // Raised with the type they draw at: the room the shorter headline gave back went
    // into these rather than into more empty space.
    private val FULL_LINES = mapOf(
        WidgetRows.Row.ADVICE to 21f,
        WidgetRows.Row.WINDOW to 23f,
        WidgetRows.Row.TOMORROW to 21f,
        WidgetRows.Row.FOOTER to 21f,
    )

    /**
     * The number sits beside these rather than above them, so it is not among them. Its
     * height is not nothing, though — see [besideDp].
     */
    private val COMPACT_LINES = mapOf(
        WidgetRows.Row.BAND to 14f,
        WidgetRows.Row.ADVICE to 14f,
        WidgetRows.Row.WINDOW to 19f,
        WidgetRows.Row.AVERAGE to 14f,
        WidgetRows.Row.TOMORROW to 14f,
        WidgetRows.Row.FOOTER to 13f,
    )

    private fun lines(face: WidgetFace): Map<WidgetRows.Row, Float> = when (face) {
        WidgetFace.LARGE -> FULL_LINES
        // Same lines as the 2x1; the difference is that the average rides the window
        // rather than taking a line, which [WidgetRows.contentDp] sees through the rows.
        WidgetFace.COMPACT, WidgetFace.WIDE -> COMPACT_LINES
        WidgetFace.MINI -> MINI_LINES
    }

    /**
     * The gap a face leaves between its background and its text, per side, at
     * [WidgetPadding.NORMAL].
     *
     * The three differ because they have very different room to give: 3dp reads as a
     * margin on one cell, where 3dp on a 4x2 would read as a mistake.
     */
    fun containerPaddingDp(face: WidgetFace, factor: Float = 1f): Float = factor * when (face) {
        WidgetFace.LARGE -> 12f
        WidgetFace.COMPACT, WidgetFace.WIDE -> 8f
        WidgetFace.MINI -> 3f
    }

    /**
     * Fixed vertical space a face spends on something other than padding or a row.
     *
     * Only the large face has any: the gap under its header. Separated from the padding
     * because that is adjustable and this is not — it belongs to the layout, not to taste.
     */
    private fun fixedSpacingDp(face: WidgetFace): Float = when (face) {
        WidgetFace.LARGE -> 6f
        WidgetFace.COMPACT, WidgetFace.WIDE, WidgetFace.MINI -> 0f
    }

    /**
     * What the reading occupies on a face that draws it *beside* the rows.
     *
     * Only the compact face does. Its height is therefore the taller of two columns rather
     * than the sum of everything, which went unmodelled while the reading was a single
     * figure shorter than any row set worth drawing — a zero that was right by accident.
     *
     * Stacked into a fraction it is two lines and a rule, and it outgrows a short row set
     * easily. Left at zero, the fitting sized the face from rows the reading was already
     * taller than, so the margin and padding settings moved the rows and left the reading
     * where it was.
     */
    private fun besideDp(face: WidgetFace, shape: HeadlineShape): Float = when (face) {
        WidgetFace.COMPACT, WidgetFace.WIDE ->
            if (shape == HeadlineShape.STACKED) 52f else 30f
        WidgetFace.LARGE, WidgetFace.MINI -> 0f
    }

    /**
     * What the reading occupies on a face that draws it *above* the rows.
     *
     * Only the large face varies with shape here. Pairing the peak beside the reading took
     * the headline from 56sp to 43, which is about 14dp of height it had been reserving
     * and no longer needs — the room now in its lines. Turning the pairing off gives the
     * reading its full size back, and the estimate has to follow or the face would
     * reserve for the short one and draw the tall one.
     *
     * The 1x1 keeps its figure among its lines: its headline barely moves between shapes,
     * and its calibration predates the pairing, so changing the estimate would leave a
     * measured budget describing content that no longer matches it.
     */
    private fun headlineDp(face: WidgetFace, shape: HeadlineShape): Float = when (face) {
        WidgetFace.LARGE -> if (shape == HeadlineShape.SOLO) 68f else 54f
        WidgetFace.COMPACT, WidgetFace.WIDE, WidgetFace.MINI -> 0f
    }

    /**
     * What a face's visible rows occupy stacked, in dp.
     *
     * A row drawn on another's line costs no height while that other row is shown, which
     * is the same rule [WidgetFace.linesUsed] counts by. Summing every visible row instead
     * made the 4x1 reserve 14dp for an average that shares the window's line, and a face
     * that believes it needs height it does not shrinks its text to free room that was
     * never occupied.
     *
     * A rider whose host is hidden does take a line, since it is drawn where the host
     * would have been.
     */
    private fun stackDp(face: WidgetFace, rows: WidgetRows): Float {
        val heights = lines(face)
        return WidgetRows.Row.entries
            .filter(rows::shows)
            .filterNot { rider -> face.attached[rider]?.let(rows::shows) == true }
            .sumOf { heights[it]?.toDouble() ?: 0.0 }
            .toFloat()
    }

    /**
     * What a face's visible rows occupy at 100%, in dp.
     *
     * @param fontScale the device's own text-size setting. `sp` is multiplied by it before
     *   anything here applies, so leaving it out made every estimate too small on a phone
     *   whose system font is already enlarged.
     * @param paddingFactor see [WidgetPadding]. Counted here because the padding competes
     *   with the text for the same height — which is why loosening it shrinks the type and
     *   tightening it is a way to buy type back.
     */
    fun contentDp(
        face: WidgetFace,
        rows: WidgetRows,
        fontScale: Float = 1f,
        paddingFactor: Float = 1f,
        shape: HeadlineShape = HeadlineShape.PAIRED,
    ): Float = (
        // The taller of the two columns, not their sum: the compact face puts the reading
        // beside the rows, the others above them. Each face has one of the two terms.
        maxOf(
            stackDp(face, rows) + headlineDp(face, shape),
            besideDp(face, shape),
        ) +
            2 * containerPaddingDp(face, paddingFactor) +
            fixedSpacingDp(face)
        ) * fontScale

    /**
     * The height each small face has, derived from where it was seen to overflow.
     *
     * The 1x1 overflowed above 120%, and the 2x1 and 4x2 above 110%, each drawing its
     * default rows. Rather than freeze those as ceilings on the setting — which would have
     * been wrong the moment a row was added or removed — they are read backwards into the
     * height each face must have had, and [contentDp] then does the arithmetic for any row
     * set. One measurement per face, generalised by the line heights.
     *
     * This is why fewer rows buys larger text: the budget is fixed, so a shorter row set
     * divides into it further.
     *
     * The figures disagree by a few percent about what a cell of height is, which is the
     * error in the line estimates showing through. Each face keeps its own rather than a
     * shared average, since each was measured against the face it constrains.
     *
     * The 4x2 went without one of these for a while, on the grounds that nothing had been
     * seen to overflow there — which was a statement about what had been looked at, not
     * about the face. Its footer clipped above 110% just as the others did. A launcher
     * reports a cell size larger than what is actually drawable inside it, so trusting that
     * figure alone was never going to hold for any face.
     *
     * Written as literals rather than computed from [contentDp], which is the point. A
     * budget is a property of the cell the launcher hands out; the content is what has to
     * fit inside it. Deriving one from the other coupled them, so making a line taller
     * grew the budget in step and the face went on permitting the same scale it did when
     * its content was shorter — over-permitting by exactly the amount that was added.
     *
     * Each is the content its face needed at the moment it was measured, times the scale
     * at which it was seen to overflow:
     *
     *   MINI     75.0 x 1.2
     *   COMPACT  76.0 x 1.1
     *   LARGE   174.0 x 1.1
     *
     * They are only to be changed by measuring again on a screen.
     */
    val budgetDp: Map<WidgetFace, Float> = mapOf(
        WidgetFace.MINI to 90.0f,
        WidgetFace.COMPACT to 83.6f,
        // One cell tall, like the 2x1, so the same measurement describes it.
        WidgetFace.WIDE to 83.6f,
        WidgetFace.LARGE to 191.4f,
    )

    /**
     * The scale a face will really draw at, which is the requested one only when there is
     * room for it.
     *
     * @param availableDp the height the launcher says the widget got. Narrows the
     *   calibrated budget but never widens it — a generous cell does not make the line
     *   estimates any more trustworthy. Left out by a caller that cannot measure one.
     * @param verticalPaddingDp what the background gives up top and bottom together. Comes
     *   straight off the height, since a background the content is drawn inside is the room
     *   the content actually has. A total rather than one margin doubled, because an offset
     *   makes the two sides differ.
     */
    fun drawnScale(
        face: WidgetFace,
        rows: WidgetRows,
        requested: Float,
        fontScale: Float = 1f,
        availableDp: Float = Float.POSITIVE_INFINITY,
        verticalPaddingDp: Float = 0f,
        paddingFactor: Float = 1f,
        shape: HeadlineShape = HeadlineShape.PAIRED,
    ): Float = layout(
        face = face,
        rows = rows,
        requested = requested,
        fontScale = fontScale,
        availableDp = availableDp,
        verticalPaddingDp = verticalPaddingDp,
        paddingFactor = paddingFactor,
        shape = shape,
    ).scale

    /**
     * What a face will actually draw at: a text scale, and the margin it can afford.
     *
     * The two have to be settled together, and the margin comes first. Someone setting one
     * is saying how large the background should be — usually to match the app icons beside
     * it — so the text shrinks to suit, all the way down to
     * [WidgetAppearance.MIN_INSET_TEXT_SCALE].
     *
     * That floor is below the one automatic fitting uses, deliberately. Stopping at
     * [WidgetAppearance.MIN_TEXT_SCALE] here meant the 1x1 would not take more than about
     * 15dp a side and the 2x1 about 11, which is short of what matching an icon needs — the
     * margin was being overruled by a limit that exists for a different purpose.
     *
     * Only when even that floor leaves the content too tall does the margin give back the
     * remainder, because content being clipped is the one outcome that is never acceptable.
     */
    fun layout(
        face: WidgetFace,
        rows: WidgetRows,
        requested: Float,
        fontScale: Float = 1f,
        availableDp: Float = Float.POSITIVE_INFINITY,
        verticalPaddingDp: Float = 0f,
        paddingFactor: Float = 1f,
        shape: HeadlineShape = HeadlineShape.PAIRED,
    ): FaceLayout {
        val cell = minOf(budgetDp.getValue(face), availableDp)
        val atUnitScale = contentDp(face, rows, fontScale, paddingFactor, shape)

        val scale = WidgetAppearance.fitScale(
            requested = requested,
            // Floored above zero rather than at it: fitScale reads a non-positive height as
            // "this caller cannot measure itself" and hands back the requested scale, which
            // for a face inset to nothing is the one answer that would certainly be wrong.
            available = (cell - verticalPaddingDp).coerceAtLeast(MIN_AVAILABLE_DP),
            neededAtUnitScale = atUnitScale,
            // The lower floor applies only when a margin is what is doing the squeezing.
            // Rows competing for a cell still stop at the ordinary one, which is what makes
            // the row caps meaningful rather than a formality.
            floor = if (verticalPaddingDp > 0f) {
                WidgetAppearance.MIN_INSET_TEXT_SCALE
            } else {
                WidgetAppearance.MIN_TEXT_SCALE
            },
        )

        return FaceLayout(
            scale = scale,
            verticalPadding = minOf(
                verticalPaddingDp,
                (cell - atUnitScale * scale).coerceAtLeast(0f),
            ),
        )
    }

    /**
     * The largest margin a face can take before it would have to clip, in dp, counting top
     * and bottom together. What [layout] clamps to, exposed so the settings screen can say
     * what a widget will really use.
     */
    fun maxVerticalPadding(
        face: WidgetFace,
        rows: WidgetRows,
        requested: Float,
        fontScale: Float = 1f,
        paddingFactor: Float = 1f,
    ): Float = layout(
        face = face,
        rows = rows,
        requested = requested,
        fontScale = fontScale,
        verticalPaddingDp = Float.MAX_VALUE,
        paddingFactor = paddingFactor,
    ).verticalPadding

    private const val MIN_AVAILABLE_DP = 1f
}

/** A face's resolved vertical arithmetic: how large its text is, and how much margin fits. */
data class FaceLayout(val scale: Float, val verticalPadding: Float)
