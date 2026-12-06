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
 * Rows a given size does not have are simply ignored by it — the 1x1 has no advice line or
 * footer to hide. Each flag means "show this where it exists".
 */
data class WidgetRows(
    val band: Boolean = true,
    val advice: Boolean = true,
    val window: Boolean = true,
    val peakAverage: Boolean = true,
    val tomorrow: Boolean = true,
    val footer: Boolean = true,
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
        Row.PEAK_AVERAGE -> peakAverage
        Row.TOMORROW -> tomorrow
        Row.FOOTER -> footer
    }

    enum class Row { NUMBER, BAND, ADVICE, WINDOW, PEAK_AVERAGE, TOMORROW, FOOTER }
}

data class WidgetAppearance(
    val rows: WidgetRows = WidgetRows(),
    val background: WidgetBackground = WidgetBackground.FOLLOW_APP,
    /** 0f transparent to 1f opaque. Applies to the background only. */
    val opacity: Float = DEFAULT_OPACITY,
    val textTone: WidgetTextTone = WidgetTextTone.AUTOMATIC,
    /** Multiplier on every font size on the face. */
    val textScale: Float = DEFAULT_TEXT_SCALE,
) {
    /**
     * Opacity as the face should apply it: zero when the background is off, regardless of
     * what the slider says. Leaving a stored value to be applied to a background that is
     * not drawn is how a "transparent" widget ends up with a faint box behind it.
     */
    val effectiveOpacity: Float
        get() = if (background == WidgetBackground.NONE) 0f else opacity.coerceIn(0f, 1f)

    val effectiveTextScale: Float
        get() = textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)

    /**
     * Whether a face with a fixed line budget still has room for its least important lines.
     *
     * The small faces cannot grow: a 2x1 has four lines and a 1x1 has three, and bigger
     * type does not make the cell bigger. Past these points the content has to go somewhere,
     * and the only choices are to truncate every line — "Safe today" became "Sa…" — or to
     * drop one and keep the rest legible. Dropping is the better failure: the band is
     * already encoded in the number's colour, and the source and age are the least urgent
     * thing on the face.
     */
    val showsBandLabel: Boolean get() = showsBandLabel(effectiveTextScale)

    val showsFooter: Boolean get() = showsFooter(effectiveTextScale)

    /** The 1x1 is tighter still, and its third line is the first thing it can spare. */
    val showsMiniPeak: Boolean get() = showsMiniPeak(effectiveTextScale)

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

        /**
         * Bounds on the scale. Below the floor the 1x1's 8sp footer stops being legible;
         * above the ceiling the large face's longest line wraps on a four-cell widget.
         */
        const val MIN_TEXT_SCALE: Float = 0.8f
        const val MAX_TEXT_SCALE: Float = 1.4f

        /** Scales past which a face starts shedding lines rather than truncating them. */
        const val BAND_LABEL_LIMIT: Float = 1.1f
        const val FOOTER_LIMIT: Float = 1.25f
        const val MINI_PEAK_LIMIT: Float = 1.2f

        // Taken against whatever scale a face actually ends up drawing at, which is not
        // always the requested one — see [fitScale].
        fun showsBandLabel(scale: Float): Boolean = scale <= BAND_LABEL_LIMIT

        fun showsFooter(scale: Float): Boolean = scale <= FOOTER_LIMIT

        fun showsMiniPeak(scale: Float): Boolean = scale <= MINI_PEAK_LIMIT

        /**
         * The largest scale at or below [requested] whose content still fits.
         *
         * Shrinking to fit beats dropping a line, so a face that can measure itself should
         * do this before falling back on shedding. [available] and [neededAtUnitScale] are
         * in the same unit; the latter is what the face's lines occupy at 100%.
         *
         * A face that cannot measure itself passes no limit and keeps the requested scale —
         * guessing at a cell size would be worse than the shedding rules it falls back on.
         */
        fun fitScale(
            requested: Float,
            available: Float,
            neededAtUnitScale: Float,
        ): Float {
            if (available <= 0f || neededAtUnitScale <= 0f) return requested
            // Never below the floor: past that the text stops being readable, and losing a
            // line is the better trade.
            return minOf(requested, available / neededAtUnitScale)
                .coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)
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
