package dev.guttermonk.openuv.core.ui

/**
 * What the widget's backdrop does. Mirrors the vocabulary Breezy Weather uses.
 *
 * [slug] is the persisted form, as with [dev.guttermonk.openuv.core.SourceId]. Storing the
 * constant's own name would make the storage format depend on the identifier surviving
 * both renaming in source and obfuscation by R8 — neither of which fails loudly. It just
 * stops matching, and every stored setting quietly reverts to its default.
 */
enum class WidgetBackground(val slug: String) {
    /** Fully transparent: the wallpaper shows through and [WidgetAppearance.opacity] is moot. */
    NONE("none"),

    /** Light or dark according to the system theme, like the rest of the app. */
    FOLLOW_APP("follow-app"),

    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromSlug(slug: String?): WidgetBackground? = entries.firstOrNull { it.slug == slug }
    }
}

/**
 * How much room a face leaves between its background and its text.
 *
 * A multiplier on each face's own padding rather than one figure in dp, because the three
 * do not start from the same place — 3dp a side on the 1x1 against 12 on the 4x2 — and a
 * single absolute value would flatten that. [NORMAL] leaves every face exactly as it was.
 *
 * Worth adjusting because this padding competes with the text for the same height: on the
 * 2x1 it is 16 of the 76dp the face needs, more than two of its four lines.
 */
enum class WidgetPadding(val slug: String, val factor: Float) {
    /** Text to the edge of the background. Buys the most room, looks the tightest. */
    NONE("none", 0f),
    TIGHT("tight", 0.5f),
    NORMAL("normal", 1f),
    ROOMY("roomy", 1.5f),
    ;

    companion object {
        fun fromSlug(slug: String?): WidgetPadding? = entries.firstOrNull { it.slug == slug }
    }
}

/** Which way the text leans. `AUTOMATIC` is derived from the background. */
enum class WidgetTextTone(val slug: String) {
    AUTOMATIC("automatic"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromSlug(slug: String?): WidgetTextTone? = entries.firstOrNull { it.slug == slug }
    }
}

/**
 * Which rows a face draws.
 *
 * The UV number is not here: a widget showing nothing is not a configuration anyone wants,
 * and every other row is a refinement of it.
 *
 * A set on its own says nothing about whether a given face can honour it — that is
 * [WidgetFace]'s job. Always read one back through [WidgetAppearance.rowsFor], which
 * normalises it for the face asking.
 */
data class WidgetRows(
    val band: Boolean = true,
    val advice: Boolean = true,
    val window: Boolean = true,
    val average: Boolean = true,
    val tomorrow: Boolean = true,
    val footer: Boolean = true,
    /**
     * The order a face draws these in.
     *
     * Holds every optional row, shown or not, so that hiding one and showing it again puts
     * it back where it was rather than at the end. Read through [ordered], which repairs a
     * stored list that has gone stale — a row added in a later version would otherwise
     * simply never be drawn.
     */
    val order: List<Row> = Row.OPTIONAL,
) {
    /**
     * Roughly what these rows occupy at 100%, in dp, for a face whose line heights are
     * given. Feeds [WidgetAppearance.fitScale], so turning a row off buys room for larger
     * type rather than just leaving a gap.
     */
    fun contentDp(lineHeights: Map<Row, Float>): Float =
        Row.entries.filter(::shows).sumOf { lineHeights[it]?.toDouble() ?: 0.0 }.toFloat()

    fun shows(row: Row): Boolean = when (row) {
        Row.NUMBER -> true
        Row.BAND -> band
        Row.ADVICE -> advice
        Row.WINDOW -> window
        Row.AVERAGE -> average
        Row.TOMORROW -> tomorrow
        Row.FOOTER -> footer
    }

    /** How many optional rows are on. The number is excluded: it is never a choice. */
    val shown: Int get() = Row.OPTIONAL.count(::shows)

    /**
     * [order], repaired: every optional row exactly once and nothing else.
     *
     * Stored orders outlive the code that wrote them. A duplicate, a row retired since, or
     * one added since all have to resolve to something drawable, and dropping a row because
     * an old list did not mention it would be the worst of the available failures — the
     * widget would simply stop showing it with no setting to explain why.
     */
    fun ordered(): List<Row> =
        order.distinct().filter { it in Row.OPTIONAL } + Row.OPTIONAL.filterNot { it in order }

    /** Visible rows, in the order the user put them in. What a face iterates to draw. */
    fun visible(): List<Row> = ordered().filter(::shows)

    /**
     * Moves one row within [subset], leaving every row outside it where it was.
     *
     * The subset is what a face offers, which is not always all six — the 1x1 shows three.
     * Reordering those three must not disturb where the other rows sit for the faces that
     * do draw them, since all of this comes out of one list.
     */
    fun movedWithin(subset: Set<Row>, from: Int, to: Int): WidgetRows {
        val full = ordered()
        val slots = full.indices.filter { full[it] in subset }
        val members = slots.map { full[it] }.toMutableList()
        if (from !in members.indices) return this

        members.add(to.coerceIn(0, members.size - 1), members.removeAt(from))

        val rebuilt = full.toMutableList()
        slots.forEachIndexed { slot, position -> rebuilt[position] = members[slot] }
        return copy(order = rebuilt)
    }

    fun with(row: Row, on: Boolean): WidgetRows = when (row) {
        // Silently ignored rather than rejected: the number is drawn by every face
        // unconditionally, so there is no state here for a caller to set.
        Row.NUMBER -> this
        Row.BAND -> copy(band = on)
        Row.ADVICE -> copy(advice = on)
        Row.WINDOW -> copy(window = on)
        Row.AVERAGE -> copy(average = on)
        Row.TOMORROW -> copy(tomorrow = on)
        Row.FOOTER -> copy(footer = on)
    }

    /**
     * Per-row `and`. Used to carry a user's old choices into a narrower set of defaults.
     *
     * `copy` rather than a fresh instance so the receiver's [order] survives: this combines
     * which rows are on, and has no business rearranging them.
     */
    infix fun and(other: WidgetRows): WidgetRows = copy(
        band = band && other.band,
        advice = advice && other.advice,
        window = window && other.window,
        average = average && other.average,
        tomorrow = tomorrow && other.tomorrow,
        footer = footer && other.footer,
    )

    /** [slug] is the persisted form, for the same reason [WidgetBackground.slug] is. */
    enum class Row(val slug: String) {
        NUMBER("number"),
        BAND("band"),
        ADVICE("advice"),
        WINDOW("window"),
        AVERAGE("average"),
        TOMORROW("tomorrow"),
        FOOTER("footer"),
        ;

        companion object {
            /** Every row a user can actually turn on or off, in the order faces draw them. */
            val OPTIONAL: List<Row> = entries.filterNot { it == NUMBER }
        }
    }

    companion object {
        val NONE = WidgetRows(
            band = false,
            advice = false,
            window = false,
            average = false,
            tomorrow = false,
            footer = false,
        )
    }
}

/**
 * The three widgets, each with its own row budget.
 *
 * Rows are configured per face rather than once globally, because a single set could only
 * ever be honoured by the largest. A global switch reading "Protection advice: on" while
 * the 1x1 silently ignored it was worse than not offering the choice.
 *
 * [cap] is what makes the per-face choice safe. Line heights differ, so a count is only a
 * proxy for height — but it is the one a user can see and reason about, and it bounds the
 * worst case tightly enough to keep the result legible.
 *
 * Legible, specifically, rather than merely unclipped: six rows on the compact face do fit,
 * at [WidgetAppearance.MIN_TEXT_SCALE], where its smallest line lands at 8sp on a two-cell
 * widget. The floor stops the clipping; the cap is what stops the answer being "everything
 * at once, all of it tiny". See `FaceGeometryTest`, which pins both claims down.
 */
enum class WidgetFace(
    val slug: String,
    /** Rows this face is physically able to draw. */
    val optional: Set<WidgetRows.Row>,
    /** How many of [optional] may be on at once; `null` for no limit. */
    val cap: Int?,
    val defaults: WidgetRows,
) {
    /**
     * 4x2 down to 2x1. Every row fits at the default scale, so nothing is capped.
     *
     * The peak is not among them: it sits beside the reading, which is one place and
     * enough. See [WidgetAppearance.headlinePeak].
     */
    LARGE("large", ALL_OPTIONAL, null, WidgetRows()),

    /**
     * 4x1. The compact layout with four cells of width instead of two.
     *
     * Its own face rather than a wider 2x1, because it diverges in a way settings have to
     * describe: it puts the average on the window's line, as the 4x2 does, which changes
     * how many lines there are and so what the cap and the drag order mean. Divergences
     * that only change what a line *says* — real times instead of rounded hours — stay
     * derived from the width, since nothing in the settings describes those.
     *
     * Same single cell of height as the 2x1, so the same budget and the same four-line
     * limit. Merging the average into the window line spends one fewer of them.
     */
    WIDE(
        "wide",
        ALL_OPTIONAL,
        4,
        WidgetRows(
            band = true,
            advice = false,
            window = true,
            average = true,
            tomorrow = false,
            footer = true,
        ),
    ),

    /**
     * 2x1. Four lines beside the number, which is what it has always drawn — so the cap
     * costs nobody a row and only opens up substitution: advice in place of the band, say.
     */
    COMPACT(
        "compact",
        ALL_OPTIONAL,
        4,
        WidgetRows(
            band = true,
            advice = false,
            window = true,
            average = true,
            tomorrow = false,
            footer = true,
        ),
    ),

    /**
     * 1x1. Two lines under the number.
     *
     * Advice, tomorrow and the footer are absent rather than merely capped: one cell is
     * about eleven characters wide, and "Shade at midday · shirt · hat · SPF 30+" truncates
     * to "Sha…" there. Offering a row that can only be shown uselessly would recreate the
     * dishonesty this split was meant to fix.
     */
    MINI(
        "mini",
        setOf(
            WidgetRows.Row.BAND,
            WidgetRows.Row.WINDOW,
            WidgetRows.Row.AVERAGE,
        ),
        2,
        WidgetRows(
            band = false,
            advice = false,
            window = true,
            average = true,
            tomorrow = false,
            footer = false,
        ),
    ),
    ;

    /**
     * Rows this face draws on another row's line rather than on a line of their own.
     *
     * The large face puts the average on the window's line, so moving the average has no
     * effect there — it goes where the window goes. A list that offered a handle for it
     * anyway invited the user to drag something that could not move, which is the same
     * dishonesty as a switch for a row that is never drawn.
     *
     * Keyed by the rider, valued by what it rides. Both keep their own switch: sharing a
     * line is about position, not about visibility.
     */
    /**
     * Whether the reading and the peak default to whole numbers on this face.
     *
     * Only the 1x1, where the number is the face: one cell is about eleven characters wide
     * at the headline size, and `2.3/7.4` either overflows or drags the whole face down to
     * a size that defeats the point of showing a decimal. Every wider face has the room, so
     * it defaults to the more precise form and the user can round it if they prefer.
     */
    val roundsByDefault: Boolean
        get() = this == MINI

    val attached: Map<WidgetRows.Row, WidgetRows.Row>
        get() = when (this) {
            LARGE, WIDE -> mapOf(WidgetRows.Row.AVERAGE to WidgetRows.Row.WINDOW)
            // Both draw the average on a line of its own, so it moves on its own.
            COMPACT, MINI -> emptyMap()
        }

    /**
     * How many lines a row set actually occupies here.
     *
     * Not the same as how many rows are on: a row drawn on another's line costs nothing
     * while that other row is shown. The cap counts these rather than rows, or merging two
     * rows onto one line would free a line and still spend a slot — which would make the
     * merge pointless on the one face it was done for.
     *
     * A rider whose host is hidden does take a line: it is drawn where the host would have
     * been rather than dropped with it.
     */
    fun linesUsed(rows: WidgetRows): Int =
        movable(rows).count(rows::shows) +
            attached.count { (rider, host) -> rows.shows(rider) && !rows.shows(host) }

    /** The rows a user can actually reorder here: everything that owns its own line. */
    fun movable(rows: WidgetRows): List<WidgetRows.Row> =
        rows.ordered().filter { it in optional && it !in attached }

    /** What rides [row] on this face, in the order the rows list has them. */
    fun riders(rows: WidgetRows, row: WidgetRows.Row): List<WidgetRows.Row> =
        rows.ordered().filter { it in optional && attached[it] == row }

    /**
     * Whether [row] may be switched on. False once the cap is reached, which the screen
     * shows by disabling the remaining switches rather than letting a tap do nothing.
     */
    fun canEnable(rows: WidgetRows, row: WidgetRows.Row): Boolean = when {
        row !in optional -> false
        cap == null -> true
        // Already on: it can always be turned off and back on again.
        rows.shows(row) -> true
        else -> linesUsed(normalize(rows)) < cap
    }

    /**
     * The nearest row set this face can actually draw.
     *
     * Applied on both read and write. The screen will not produce an illegal set, but
     * stored preferences outlive the code that wrote them — a set carried over from a
     * version with different caps, or simply edited by hand, must still render.
     */
    fun normalize(rows: WidgetRows): WidgetRows {
        var result = rows
        WidgetRows.Row.OPTIONAL
            .filterNot { it in optional }
            .forEach { result = result.with(it, false) }

        if (cap != null) {
            for (row in SHED_ORDER) {
                if (linesUsed(result) <= cap) break
                result = result.with(row, false)
            }
        }
        return result
    }

    /**
     * This face's rows for someone upgrading from the single global set.
     *
     * Starts from the defaults and subtracts whatever the user had explicitly hidden, so an
     * intent like "I never want the footer" survives while the arrangement each face is
     * known to have room for is restored. Taking the old set wholesale would be worse: it
     * defaulted to all six on, which no small face could honour, so almost every install
     * would arrive over its cap and have two rows shed by [normalize] instead.
     */
    fun adopt(legacy: WidgetRows): WidgetRows = normalize(defaults and legacy)

    companion object {
        fun fromSlug(slug: String?): WidgetFace? = entries.firstOrNull { it.slug == slug }

        /**
         * Least missed first, for a set that arrives over its cap.
         *
         * The window times are last because they are the one row the widget exists to show,
         * and the band is shed before the figures because the number's colour already
         * encodes it.
         */
        private val SHED_ORDER = listOf(
            WidgetRows.Row.FOOTER,
            WidgetRows.Row.TOMORROW,
            WidgetRows.Row.BAND,
            WidgetRows.Row.ADVICE,
            WidgetRows.Row.AVERAGE,
            WidgetRows.Row.WINDOW,
        )
    }
}

/**
 * Spelled out as a private top-level value rather than a companion one: an enum constant's
 * arguments are evaluated before its own companion object is initialised, so referring to
 * `WidgetFace.ALL_OPTIONAL` from the constants above would read null.
 */
private val ALL_OPTIONAL: Set<WidgetRows.Row> = WidgetRows.Row.OPTIONAL.toSet()

/**
 * What one face draws, how large, and how much room it leaves around it.
 *
 * All three are per face because all three compete for the same height, which differs by a
 * factor of four between the 1x1 and the 4x2. Colours do not compete for anything and stay
 * global.
 */
data class FaceSettings(
    val rows: WidgetRows,
    val textScale: Float = WidgetAppearance.DEFAULT_TEXT_SCALE,
    /** Room between the background and the text. Trades directly against [textScale]. */
    val padding: WidgetPadding = WidgetPadding.NORMAL,
    /**
     * Whether today's peak is drawn beside the current reading, as `2/7.4`.
     *
     * Not a row, and so not subject to the cap: it rides on a line that is always drawn
     * and costs no height of its own. It is the only place the peak appears: a row saying
     * the same number in a different position was redundant by construction, and two
     * switches for one figure read as though they did different things.
     *
     * On at the default: the reading at 8am tells you almost nothing on its own, and the
     * peak is what decides whether sunscreen goes in the bag.
     */
    val headlinePeak: Boolean = true,
    /**
     * Whether the current reading is drawn as a whole number rather than to one decimal
     * place. See [wholeNumber] for which way a whole number rounds.
     *
     * Separate from [roundPeak] rather than one switch for both, because the two figures
     * are read differently: the peak is a planning number worth a decimal on any face,
     * while the reading at this instant is noise below the point and the sources disagree
     * about it anyway. Defaults per face — see [WidgetFace.roundsByDefault].
     */
    val roundCurrent: Boolean = false,
    /** Whether today's peak is drawn as a whole number. See [roundCurrent]. */
    val roundPeak: Boolean = false,
) {
    companion object {
        fun defaults(face: WidgetFace): FaceSettings = FaceSettings(
            rows = face.defaults,
            roundCurrent = face.roundsByDefault,
            roundPeak = face.roundsByDefault,
        )
    }
}

/**
 * Everything the user can change about how a widget looks.
 *
 * Split deliberately: rows and text size are per face, because they compete for a height
 * that differs by a factor of four between the 1x1 and the 4x2. Background, opacity and
 * text colour are global, because nothing about them depends on how much room there is.
 */
data class WidgetAppearance(
    val large: FaceSettings = FaceSettings.defaults(WidgetFace.LARGE),
    val wide: FaceSettings = FaceSettings.defaults(WidgetFace.WIDE),
    val compact: FaceSettings = FaceSettings.defaults(WidgetFace.COMPACT),
    val mini: FaceSettings = FaceSettings.defaults(WidgetFace.MINI),
    val background: WidgetBackground = WidgetBackground.FOLLOW_APP,
    /** 0f transparent to 1f opaque. Applies to the background only. */
    val opacity: Float = DEFAULT_OPACITY,
    val textTone: WidgetTextTone = WidgetTextTone.AUTOMATIC,
    /**
     * How far the drawn background is held back from the cell it was given, in dp.
     *
     * Expressed as an inset rather than a width or a height because a widget is not given
     * a size it can choose: the launcher hands it a cell, and all the widget can do is
     * decline to paint some of it. Separate on each axis, since the thing that usually
     * wants narrowing is a 4x2's width rather than its height.
     */
    val insetX: Float = DEFAULT_INSET,
    val insetY: Float = DEFAULT_INSET,
    /**
     * How far down (positive) or up (negative) to shift the drawn background, in dp.
     *
     * Separate from [insetY] because the two answer different questions, and an inset
     * cannot answer this one: it takes the same amount off the top and the bottom, so it
     * can only ever shrink a background about its own centre, never move it.
     *
     * A launcher does not lay widgets out on the same baseline as app icons — an icon cell
     * reserves room beneath for a label and a widget cell does not — so a widget sized to
     * match the icons beside it still sits high. By how much is launcher-specific and not
     * derivable from anything the widget is told, which is why this is a dial rather than
     * a calculation.
     */
    val offsetY: Float = DEFAULT_OFFSET,
    /**
     * Corner radius in dp, or `null` to leave it to the launcher.
     *
     * `null` is the default and means nothing is set at all, which is what every version up
     * to now did — on Android 12 and later the system rounds a widget background to match
     * the rest of the home screen, and overriding that should be a choice rather than a
     * side effect of the setting appearing.
     */
    val cornerRadius: Float? = null,
) {
    fun settings(face: WidgetFace): FaceSettings = when (face) {
        WidgetFace.LARGE -> large
        WidgetFace.WIDE -> wide
        WidgetFace.COMPACT -> compact
        WidgetFace.MINI -> mini
    }

    /** The stored rows, made legal for the face that is about to draw them. */
    fun rowsFor(face: WidgetFace): WidgetRows = face.normalize(settings(face).rows)

    fun textScaleFor(face: WidgetFace): Float =
        settings(face).textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)

    fun paddingFor(face: WidgetFace): WidgetPadding = settings(face).padding

    fun headlinePeakOn(face: WidgetFace): Boolean = settings(face).headlinePeak

    fun roundCurrentOn(face: WidgetFace): Boolean = settings(face).roundCurrent

    fun roundPeakOn(face: WidgetFace): Boolean = settings(face).roundPeak

    /** Changes one face, normalising whatever comes back so no illegal set can be stored. */
    fun mapFace(
        face: WidgetFace,
        transform: (FaceSettings) -> FaceSettings,
    ): WidgetAppearance {
        val updated = transform(settings(face)).let { it.copy(rows = face.normalize(it.rows)) }
        return when (face) {
            WidgetFace.LARGE -> copy(large = updated)
            WidgetFace.WIDE -> copy(wide = updated)
            WidgetFace.COMPACT -> copy(compact = updated)
            WidgetFace.MINI -> copy(mini = updated)
        }
    }

    /**
     * Opacity as the face should apply it: zero when the background is off, regardless of
     * what the slider says. Leaving a stored value to be applied to a background that is
     * not drawn is how a "transparent" widget ends up with a faint box behind it.
     */
    val effectiveOpacity: Float
        get() = if (background == WidgetBackground.NONE) 0f else opacity.coerceIn(0f, 1f)

    val effectiveInsetX: Float get() = insetX.coerceIn(0f, MAX_INSET)

    val effectiveInsetY: Float get() = insetY.coerceIn(0f, MAX_INSET)

    val effectiveOffsetY: Float get() = offsetY.coerceIn(-MAX_OFFSET, MAX_OFFSET)

    /**
     * The margin above the background, once the offset has been applied.
     *
     * Shifting down past [insetY] cannot keep the height: there is no negative margin to
     * borrow from below, so the background pins to the bottom of the cell and shortens
     * instead. That is the honest reading of "move it further down than there is room for",
     * and it degrades steadily rather than stopping dead at the limit.
     */
    val insetTop: Float get() = (effectiveInsetY + effectiveOffsetY).coerceAtLeast(0f)

    val insetBottom: Float get() = (effectiveInsetY - effectiveOffsetY).coerceAtLeast(0f)

    /** What the background gives up vertically, and so what the content does not get. */
    val verticalPadding: Float get() = insetTop + insetBottom

    val effectiveCornerRadius: Float?
        get() = cornerRadius?.coerceIn(0f, MAX_CORNER_RADIUS)

    /**
     * Which way the text should actually lean.
     *
     * `AUTOMATIC` means "contrast with the background", which is only answerable once the
     * background is known — and over a transparent widget it is not knowable at all, since
     * the wallpaper is behind it. That case follows the system theme, the same assumption
     * the launcher itself makes.
     */
    val resolvedTextTone: ResolvedTone
        get() = when (textTone) {
            WidgetTextTone.LIGHT -> ResolvedTone.LIGHT
            WidgetTextTone.DARK -> ResolvedTone.DARK
            WidgetTextTone.AUTOMATIC -> when (background) {
                WidgetBackground.LIGHT -> ResolvedTone.DARK
                WidgetBackground.DARK -> ResolvedTone.LIGHT
                WidgetBackground.FOLLOW_APP, WidgetBackground.NONE -> ResolvedTone.FOLLOW_SYSTEM
            }
        }

    companion object {
        const val DEFAULT_OPACITY: Float = 1f
        const val DEFAULT_TEXT_SCALE: Float = 1f

        /** Zero, so the background fills its cell exactly as it always has. */
        const val DEFAULT_INSET: Float = 0f

        /** Zero: centred in its cell, which is where every version until now put it. */
        const val DEFAULT_OFFSET: Float = 0f

        /**
         * Enough to clear the gap between a widget's cell and an icon's, which is the
         * misalignment this exists for and is a matter of a few dp.
         */
        const val MAX_OFFSET: Float = 24f

        /**
         * Enough to make a visible margin on any cell without being able to inset a 1x1
         * out of existence — 24 a side off one cell would leave almost nothing to paint.
         */
        const val MAX_INSET: Float = 24f

        const val MAX_CORNER_RADIUS: Float = 36f

        /**
         * Bounds on the scale. Below the floor the 1x1's smallest line stops being legible;
         * above the ceiling the large face's longest line wraps on a four-cell widget.
         */
        const val MIN_TEXT_SCALE: Float = 0.8f
        const val MAX_TEXT_SCALE: Float = 1.4f

        /**
         * How far the text may shrink when a margin is what is asking.
         *
         * Below [MIN_TEXT_SCALE] on purpose. That floor is there to stop the *automatic*
         * fitting — rows against a cell — from arriving at something unreadable, since the
         * better answer there was to cap the rows. A margin is not automatic: someone set
         * it to make the background a particular size, usually to match the app icons
         * beside it, and refusing to go below 80% simply meant they could not.
         */
        const val MIN_INSET_TEXT_SCALE: Float = 0.5f

        /**
         * The largest scale at or below [requested] whose content still fits.
         *
         * [available] and [neededAtUnitScale] are in the same unit; the latter is what the
         * face's visible rows occupy at 100%. Because it is computed from the rows actually
         * on, a face showing fewer of them gets a larger answer — which is how turning a
         * row off buys text size rather than just leaving a gap.
         *
         * Note the floor: this can decline to shrink far enough. That is deliberate, since
         * illegible is no better than clipped, and it is why [WidgetFace.cap] exists — the
         * cap keeps the row set inside what the range between the floor and the ceiling can
         * absorb, so the two mechanisms only ever have to cover for each other a little.
         */
        fun fitScale(
            requested: Float,
            available: Float,
            neededAtUnitScale: Float,
            floor: Float = MIN_TEXT_SCALE,
        ): Float {
            if (available <= 0f || neededAtUnitScale <= 0f) return requested
            return minOf(requested, available / neededAtUnitScale)
                .coerceIn(floor, MAX_TEXT_SCALE)
        }
    }
}

/**
 * A text colour the renderer can act on.
 *
 * [FOLLOW_SYSTEM] stays unresolved on purpose: the platform already switches a day/night
 * colour at draw time, and re-deriving it here would mean reading the system theme at
 * snapshot time and baking in an answer that can be stale by the time the widget is drawn.
 */
enum class ResolvedTone { LIGHT, DARK, FOLLOW_SYSTEM }
