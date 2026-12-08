package dev.guttermonk.openuv.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetAppearanceTest {

    @Test
    fun `automatic text contrasts with an explicit background`() {
        assertEquals(
            ResolvedTone.DARK,
            WidgetAppearance(background = WidgetBackground.LIGHT).resolvedTextTone,
        )
        assertEquals(
            ResolvedTone.LIGHT,
            WidgetAppearance(background = WidgetBackground.DARK).resolvedTextTone,
        )
    }

    @Test
    fun `automatic text follows the system when the background does`() {
        // Nothing here can know what the wallpaper looks like behind a transparent widget,
        // so it defers to the same assumption the launcher makes.
        assertEquals(
            ResolvedTone.FOLLOW_SYSTEM,
            WidgetAppearance(background = WidgetBackground.FOLLOW_APP).resolvedTextTone,
        )
        assertEquals(
            ResolvedTone.FOLLOW_SYSTEM,
            WidgetAppearance(background = WidgetBackground.NONE).resolvedTextTone,
        )
    }

    @Test
    fun `an explicit text tone overrides the background entirely`() {
        // Light text on a light background is a legitimate thing to ask for — over a dark
        // wallpaper with a translucent backdrop, for instance.
        WidgetBackground.entries.forEach { background ->
            assertEquals(
                ResolvedTone.LIGHT,
                WidgetAppearance(background = background, textTone = WidgetTextTone.LIGHT)
                    .resolvedTextTone,
                "background=$background",
            )
            assertEquals(
                ResolvedTone.DARK,
                WidgetAppearance(background = background, textTone = WidgetTextTone.DARK)
                    .resolvedTextTone,
                "background=$background",
            )
        }
    }

    @Test
    fun `no background means no opacity, whatever the slider was left at`() {
        // Otherwise a stored opacity gets applied to a backdrop that is meant to be absent,
        // and "none" renders as a faint box.
        val appearance = WidgetAppearance(background = WidgetBackground.NONE, opacity = 0.8f)

        assertEquals(0f, appearance.effectiveOpacity)
    }

    @Test
    fun `opacity is clamped to a drawable range`() {
        assertEquals(1f, WidgetAppearance(opacity = 4f).effectiveOpacity)
        assertEquals(0f, WidgetAppearance(opacity = -1f).effectiveOpacity)
        assertEquals(0.5f, WidgetAppearance(opacity = 0.5f).effectiveOpacity)
    }

    @Test
    fun `text scale is clamped to a legible range`() {
        // Below the floor the 1x1's smallest line stops being readable; above the ceiling
        // the large face's longest line wraps.
        assertEquals(
            WidgetAppearance.MIN_TEXT_SCALE,
            scaled(WidgetFace.MINI, 0.1f).textScaleFor(WidgetFace.MINI),
        )
        assertEquals(
            WidgetAppearance.MAX_TEXT_SCALE,
            scaled(WidgetFace.MINI, 9f).textScaleFor(WidgetFace.MINI),
        )
        assertEquals(1.15f, scaled(WidgetFace.MINI, 1.15f).textScaleFor(WidgetFace.MINI))
    }

    @Test
    fun `text scale is per face`() {
        // The three have different room, so one slider for all of them meant setting 140%
        // for the 4x2 and watching the 1x1 ignore it.
        val appearance = scaled(WidgetFace.LARGE, 1.4f)

        assertEquals(1.4f, appearance.textScaleFor(WidgetFace.LARGE))
        assertEquals(1f, appearance.textScaleFor(WidgetFace.COMPACT))
        assertEquals(1f, appearance.textScaleFor(WidgetFace.MINI))
    }

    @Test
    fun `the defaults change nothing about how the widget already looks`() {
        val defaults = WidgetAppearance()

        assertEquals(WidgetBackground.FOLLOW_APP, defaults.background)
        assertEquals(WidgetTextTone.AUTOMATIC, defaults.textTone)
        assertEquals(1f, defaults.effectiveOpacity)
        assertEquals(ResolvedTone.FOLLOW_SYSTEM, defaults.resolvedTextTone)

        WidgetFace.entries.forEach { face ->
            assertEquals(1f, defaults.textScaleFor(face), "scale for $face")
            assertEquals(face.defaults, defaults.rowsFor(face), "rows for $face")
        }
    }

    @Test
    fun `every face's defaults are inside its own cap`() {
        // Otherwise a fresh install starts over the limit and has rows shed from under it
        // before the user has touched anything.
        WidgetFace.entries.forEach { face ->
            val cap = face.cap ?: return@forEach
            assertTrue(
                face.defaults.shown <= cap,
                "$face defaults show ${face.defaults.shown} of $cap",
            )
            assertEquals(face.defaults, face.normalize(face.defaults), "$face defaults")
        }
    }

    @Test
    fun `a face never offers a row it cannot draw`() {
        // One cell is about eleven characters wide, so the advice line could only ever be
        // shown there as "Sha…". Absent beats present-and-useless.
        assertTrue(WidgetRows.Row.ADVICE !in WidgetFace.MINI.optional)
        assertTrue(WidgetRows.Row.TOMORROW !in WidgetFace.MINI.optional)
        assertTrue(WidgetRows.Row.FOOTER !in WidgetFace.MINI.optional)

        assertTrue(!WidgetFace.MINI.canEnable(WidgetRows.NONE, WidgetRows.Row.ADVICE))
    }

    @Test
    fun `a row outside the face is cleared however it got stored`() {
        val normalised = WidgetFace.MINI.normalize(WidgetRows())

        assertTrue(!normalised.advice)
        assertTrue(!normalised.tomorrow)
        assertTrue(!normalised.footer)
    }

    @Test
    fun `the cap stops a further row rather than silently dropping one`() {
        // The screen disables the remaining switches off the back of this. Letting the tap
        // through and shedding something else would mean the user's last choice removed a
        // row they had already chosen.
        val full = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)
            .with(WidgetRows.Row.AVERAGE, true)

        assertEquals(2, WidgetFace.MINI.cap)
        assertEquals(2, full.shown)
        assertTrue(!WidgetFace.MINI.canEnable(full, WidgetRows.Row.BAND))
        // Still switchable off, which is how a user makes room for the band.
        assertTrue(WidgetFace.MINI.canEnable(full, WidgetRows.Row.WINDOW))
    }

    @Test
    fun `an over-cap set is shed from the least missed end`() {
        // Only reachable from stored settings written under different caps, but it has to
        // land somewhere defensible rather than on whichever row happens to be first.
        val everything = WidgetFace.COMPACT.normalize(WidgetRows())

        assertEquals(4, everything.shown)
        assertTrue(everything.window, "the window is what the widget is for")
        assertTrue(everything.average)
        // The footer and tomorrow are the first two to go.
        assertTrue(!everything.footer)
        assertTrue(!everything.tomorrow)
    }

    @Test
    fun `rows read back are legal for every face, whatever was stored`() {
        // Exhaustive over all 128 row sets: a face must be able to draw whatever it is
        // handed, because preferences outlive the code that wrote them.
        allRowSets().forEach { stored ->
            WidgetFace.entries.forEach { face ->
                val rows = WidgetAppearance(
                    large = FaceSettings(stored),
                    compact = FaceSettings(stored),
                    mini = FaceSettings(stored),
                ).rowsFor(face)

                face.cap?.let { cap ->
                    assertTrue(rows.shown <= cap, "$face got ${rows.shown} of $cap from $stored")
                }
                WidgetRows.Row.OPTIONAL.filterNot { it in face.optional }.forEach { row ->
                    assertTrue(!rows.shows(row), "$face drew $row, which it cannot")
                }
            }
        }
    }

    @Test
    fun `changing one face leaves the others alone`() {
        val changed = WidgetAppearance()
            .mapFace(WidgetFace.COMPACT) { it.copy(rows = WidgetRows.NONE) }

        assertEquals(WidgetRows.NONE, changed.rowsFor(WidgetFace.COMPACT))
        assertEquals(WidgetFace.LARGE.defaults, changed.rowsFor(WidgetFace.LARGE))
        assertEquals(WidgetFace.MINI.defaults, changed.rowsFor(WidgetFace.MINI))
    }

    @Test
    fun `an illegal set cannot be stored even by going round the screen`() {
        val forced = WidgetAppearance().mapFace(WidgetFace.MINI) { it.copy(rows = WidgetRows()) }

        assertTrue(forced.mini.rows.shown <= 2, "stored ${forced.mini.rows}")
    }

    @Test
    fun `upgrading keeps a row the user had hidden hidden`() {
        // The 0.3.x settings were one global list. A user who turned the footer off meant
        // it, and that survives even though the list it was stored in does not.
        val legacy = WidgetRows(footer = false)

        WidgetFace.entries.forEach { face ->
            assertTrue(!face.adopt(legacy).footer, "$face resurrected the footer")
        }
    }

    @Test
    fun `upgrading from the old all-on default lands on each face's defaults`() {
        // 0.3.x defaulted every row on, which no small face could honour. Taking that set
        // wholesale would have put almost every install over its cap on first read.
        WidgetFace.entries.forEach { face ->
            assertEquals(face.defaults, face.adopt(WidgetRows()), "$face")
        }
    }

    @Test
    fun `a face shrinks to fit before it considers dropping anything`() {
        // 140% requested, but only enough room for about 105%. Scaling down keeps all the
        // content; the previous behaviour dropped a line and left "1 safe" in a cell with
        // room for more.
        val fitted = WidgetAppearance.fitScale(
            requested = 1.4f,
            available = 75f,
            neededAtUnitScale = 71f,
        )

        assertTrue(fitted < 1.4f, "should have been limited, was $fitted")
    }

    @Test
    fun `showing fewer rows buys larger text`() {
        // The whole point of pairing a cap with fitting: the budget is fixed, so a shorter
        // row set divides into it further. Without this, turning a row off just left a gap
        // and the slider still appeared to do nothing on a small widget.
        val lines = mapOf(
            WidgetRows.Row.NUMBER to 36f,
            WidgetRows.Row.WINDOW to 18f,
            WidgetRows.Row.AVERAGE to 15f,
        )
        val budget = 90f

        val both = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)
            .with(WidgetRows.Row.AVERAGE, true)
        val justWindow = WidgetRows.NONE.with(WidgetRows.Row.WINDOW, true)

        val withBoth = WidgetAppearance.fitScale(1.4f, budget, both.contentDp(lines))
        val withOne = WidgetAppearance.fitScale(1.4f, budget, justWindow.contentDp(lines))

        assertTrue(withOne > withBoth, "one row $withOne should beat two rows $withBoth")
    }

    @Test
    fun `a generous cell honours the requested scale`() {
        // The point of measuring rather than guessing: a launcher with taller cells should
        // actually give the larger text that was asked for.
        assertEquals(
            1.4f,
            WidgetAppearance.fitScale(requested = 1.4f, available = 200f, neededAtUnitScale = 71f),
        )
    }

    @Test
    fun `fitting never goes below the legible floor`() {
        // A cell too small for the content at any size still stops at the floor, and the
        // shedding rules take over from there.
        val fitted = WidgetAppearance.fitScale(
            requested = 1.4f,
            available = 10f,
            neededAtUnitScale = 71f,
        )

        assertEquals(WidgetAppearance.MIN_TEXT_SCALE, fitted)
    }

    @Test
    fun `an unmeasurable face keeps what it asked for`() {
        // Faces that cannot measure themselves pass nothing, and guessing a cell size for
        // them would be worse than the shedding rules they fall back on.
        assertEquals(
            1.4f,
            WidgetAppearance.fitScale(requested = 1.4f, available = 0f, neededAtUnitScale = 71f),
        )
    }

    @Test
    fun `slugs round-trip and are distinct`() {
        // These are the persisted storage format, so a duplicate or a typo would silently
        // map a saved setting onto the wrong value or reset it to the default.
        WidgetBackground.entries.forEach {
            assertEquals(it, WidgetBackground.fromSlug(it.slug))
        }
        WidgetTextTone.entries.forEach {
            assertEquals(it, WidgetTextTone.fromSlug(it.slug))
        }

        assertEquals(
            WidgetBackground.entries.size,
            WidgetBackground.entries.map { it.slug }.distinct().size,
        )
        assertEquals(
            WidgetTextTone.entries.size,
            WidgetTextTone.entries.map { it.slug }.distinct().size,
        )
    }

    @Test
    fun `slugs do not depend on the constant names`() {
        // The point of slugs is that renaming a constant, or R8 obfuscating one, cannot
        // change what is on disk. Asserting the literals keeps that promise checkable.
        assertEquals("none", WidgetBackground.NONE.slug)
        assertEquals("follow-app", WidgetBackground.FOLLOW_APP.slug)
        assertEquals("light", WidgetBackground.LIGHT.slug)
        assertEquals("dark", WidgetBackground.DARK.slug)

        assertEquals("automatic", WidgetTextTone.AUTOMATIC.slug)
        assertEquals("light", WidgetTextTone.LIGHT.slug)
        assertEquals("dark", WidgetTextTone.DARK.slug)
    }

    @Test
    fun `an unknown slug is rejected rather than guessed at`() {
        assertNull(WidgetBackground.fromSlug("retired-option"))
        assertNull(WidgetBackground.fromSlug(null))
        assertNull(WidgetTextTone.fromSlug(""))
    }

    @Test
    fun `every background resolves to some tone`() {
        WidgetBackground.entries.forEach { background ->
            WidgetTextTone.entries.forEach { tone ->
                assertTrue(
                    WidgetAppearance(background = background, textTone = tone)
                        .resolvedTextTone in ResolvedTone.entries,
                )
            }
        }
    }

    @Test
    fun `face and row slugs are stable and distinct`() {
        // These compose the preference keys for every per-face row, so a collision would
        // make two faces share one setting and a change would reset everybody's layout.
        assertEquals("large", WidgetFace.LARGE.slug)
        assertEquals("compact", WidgetFace.COMPACT.slug)
        assertEquals("mini", WidgetFace.MINI.slug)

        assertEquals("band", WidgetRows.Row.BAND.slug)
        assertEquals("advice", WidgetRows.Row.ADVICE.slug)
        assertEquals("window", WidgetRows.Row.WINDOW.slug)
        assertEquals("average", WidgetRows.Row.AVERAGE.slug)
        assertEquals("tomorrow", WidgetRows.Row.TOMORROW.slug)
        assertEquals("footer", WidgetRows.Row.FOOTER.slug)

        WidgetFace.entries.forEach { assertEquals(it, WidgetFace.fromSlug(it.slug)) }
        assertEquals(
            WidgetFace.entries.size,
            WidgetFace.entries.map { it.slug }.distinct().size,
        )
        assertEquals(
            WidgetRows.Row.entries.size,
            WidgetRows.Row.entries.map { it.slug }.distinct().size,
        )
    }

    @Test
    fun `the number is not something a user can turn off`() {
        // A widget showing nothing is not a configuration anyone wants, so the number is
        // excluded from the optional set and from the counting the caps are based on.
        assertTrue(WidgetRows.Row.NUMBER !in WidgetRows.Row.OPTIONAL)
        assertTrue(WidgetRows.NONE.shows(WidgetRows.Row.NUMBER))
        assertEquals(0, WidgetRows.NONE.shown)
        assertEquals(WidgetRows.NONE, WidgetRows.NONE.with(WidgetRows.Row.NUMBER, false))
    }

    @Test
    fun `rows are drawn in the order they were put in`() {
        val reversed = WidgetRows(order = WidgetRows.Row.OPTIONAL.reversed())

        assertEquals(WidgetRows.Row.OPTIONAL.reversed(), reversed.visible())
    }

    @Test
    fun `hiding a row and showing it again puts it back where it was`() {
        // The order holds every row, shown or not, precisely so this works. Storing only
        // the visible ones would send a row to the end each time it was switched back on.
        val start = WidgetRows()
        val without = start.with(WidgetRows.Row.WINDOW, false)
        val restored = without.with(WidgetRows.Row.WINDOW, true)

        assertEquals(start.visible(), restored.visible())
    }

    @Test
    fun `a stored order is repaired rather than trusted`() {
        // Preferences outlive the code that wrote them: a duplicate, a row retired since,
        // or one added since all have to resolve to something every face can draw.
        val damaged = WidgetRows(
            order = listOf(
                WidgetRows.Row.FOOTER,
                WidgetRows.Row.FOOTER,
                WidgetRows.Row.NUMBER,
            ),
        )

        assertEquals(WidgetRows.Row.OPTIONAL.size, damaged.ordered().size)
        assertEquals(WidgetRows.Row.OPTIONAL.toSet(), damaged.ordered().toSet())
        assertEquals(WidgetRows.Row.FOOTER, damaged.ordered().first(), "kept what it could")
    }

    @Test
    fun `an empty stored order falls back to the written one`() {
        assertEquals(WidgetRows.Row.OPTIONAL, WidgetRows(order = emptyList()).ordered())
    }

    @Test
    fun `moving a row within one face leaves the other faces undisturbed`() {
        // All three faces' orders come out of one list, so reordering the 1x1's three rows
        // must not shuffle the rows only the 4x2 draws.
        val subset = WidgetFace.MINI.optional
        val moved = WidgetRows().movedWithin(subset, from = 0, to = 2)

        val outsiders = WidgetRows.Row.OPTIONAL.filterNot { it in subset }
        assertEquals(outsiders, moved.ordered().filterNot { it in subset })

        // And the subset itself really did reorder.
        assertEquals(
            listOf(WidgetRows.Row.WINDOW, WidgetRows.Row.AVERAGE, WidgetRows.Row.BAND),
            moved.ordered().filter { it in subset },
        )
    }

    @Test
    fun `a move out of range is ignored rather than throwing`() {
        val rows = WidgetRows()

        assertEquals(rows.ordered(), rows.movedWithin(WidgetFace.MINI.optional, 9, 0).ordered())
        // A target past the end clamps, which is what a drag past the last row means.
        assertEquals(
            WidgetRows.Row.BAND,
            rows.movedWithin(WidgetFace.MINI.optional, 0, 99).ordered().last { it in WidgetFace.MINI.optional },
        )
    }

    @Test
    fun `carrying old settings over does not rearrange anything`() {
        // `and` combines which rows are on. Rearranging them while doing it would silently
        // undo a layout on upgrade.
        val arranged = WidgetRows(order = WidgetRows.Row.OPTIONAL.reversed())

        assertEquals(arranged.ordered(), (arranged and WidgetRows()).ordered())
    }

    @Test
    fun `normalising keeps the order it was given`() {
        val arranged = WidgetRows(order = WidgetRows.Row.OPTIONAL.reversed())

        assertEquals(
            arranged.ordered(),
            WidgetFace.LARGE.normalize(arranged).ordered(),
        )
    }

    @Test
    fun `the peak has exactly one place to appear`() {
        // It was briefly both a row and a headline figure, which is one number in two
        // settings — redundant by construction, and two switches for one figure read as
        // though they did different things.
        assertTrue(WidgetRows.Row.entries.none { it.slug == "peak" })

        WidgetFace.entries.forEach { face ->
            assertTrue(
                WidgetRows.Row.OPTIONAL.none { it.slug == "peak" },
                "$face still offers a peak row",
            )
        }
    }

    @Test
    fun `every face leads with the peak by default`() {
        val defaults = WidgetAppearance()

        WidgetFace.entries.forEach { face ->
            assertTrue(defaults.headlinePeakOn(face), "$face should lead with the peak")
        }
    }

    @Test
    fun `the headline peak is settled per face`() {
        val off = WidgetAppearance().mapFace(WidgetFace.MINI) { it.copy(headlinePeak = false) }

        assertTrue(!off.headlinePeakOn(WidgetFace.MINI))
        assertTrue(off.headlinePeakOn(WidgetFace.COMPACT))
        assertTrue(off.headlinePeakOn(WidgetFace.LARGE))
    }

    @Test
    fun `splitting the row did not move any face's budget`() {
        // The defaults were rearranged — peak out of the rows, average kept — specifically
        // so each face needs exactly what it needed before. Had that drifted, three
        // measured calibrations would silently have stopped describing their faces.
        assertEquals(75f, FaceGeometry.contentDp(WidgetFace.MINI, WidgetFace.MINI.defaults))
        assertEquals(
            76f,
            FaceGeometry.contentDp(WidgetFace.COMPACT, WidgetFace.COMPACT.defaults),
        )
    }

    @Test
    fun `a row drawn on another row's line is not offered a position of its own`() {
        // The large face puts the average on the window's line, so dragging the average
        // there did nothing — it went where the window went. Offering a handle for it was
        // the same dishonesty as a switch for a row that is never drawn.
        val rows = WidgetRows()

        assertEquals(
            WidgetRows.Row.WINDOW,
            WidgetFace.LARGE.attached[WidgetRows.Row.AVERAGE],
        )
        assertTrue(WidgetRows.Row.AVERAGE !in WidgetFace.LARGE.movable(rows))
        assertEquals(
            listOf(WidgetRows.Row.AVERAGE),
            WidgetFace.LARGE.riders(rows, WidgetRows.Row.WINDOW),
        )
    }

    @Test
    fun `a rider keeps its own switch`() {
        // Sharing a line is about position, not visibility: the figures can still be
        // turned off without the window times going with them.
        val withoutAverage = WidgetRows().with(WidgetRows.Row.AVERAGE, false)

        assertTrue(withoutAverage.shows(WidgetRows.Row.WINDOW))
        assertTrue(!withoutAverage.shows(WidgetRows.Row.AVERAGE))
        assertTrue(WidgetFace.LARGE.canEnable(withoutAverage, WidgetRows.Row.AVERAGE))
    }

    @Test
    fun `every face is reachable through the same accessors`() {
        // The 4x1 was added to the enum, the writer and the settings screen, and missed in
        // the reader — so it was written on save and never read back, keeping its
        // compiled-in defaults however it was configured. Walking the enum rather than
        // listing faces is what stops the next one being missed somewhere.
        val changed = WidgetFace.entries.fold(WidgetAppearance()) { appearance, face ->
            appearance.mapFace(face) { it.copy(textScale = 1.15f) }
        }

        WidgetFace.entries.forEach { face ->
            assertEquals(1.15f, changed.textScaleFor(face), "$face was not settable")
            assertTrue(changed.settings(face) !== WidgetAppearance().settings(face), "$face")
        }
    }

    @Test
    fun `the wide face is its own, because it diverges in a way settings describe`() {
        // Merging the average into the window's line changes how many lines there are, and
        // so what the cap and the drag order mean. One settings group could not say "two
        // rows" for the 2x1 and "one" for the 4x1 — it would only move the lie.
        assertEquals(
            WidgetRows.Row.WINDOW,
            WidgetFace.WIDE.attached[WidgetRows.Row.AVERAGE],
        )
        assertTrue(WidgetFace.COMPACT.attached.isEmpty())

        // Same single cell of height, so the same limit and the same budget.
        assertEquals(WidgetFace.COMPACT.cap, WidgetFace.WIDE.cap)
    }

    @Test
    fun `the cap counts lines, not rows`() {
        // Otherwise merging two rows onto one line would free a line and still spend a
        // slot, which would make the merge pointless on the face it was done for.
        val rows = WidgetRows.NONE
            .with(WidgetRows.Row.WINDOW, true)
            .with(WidgetRows.Row.AVERAGE, true)

        assertEquals(2, rows.shown)
        assertEquals(1, WidgetFace.WIDE.linesUsed(rows), "the pair shares one line")
        assertEquals(2, WidgetFace.COMPACT.linesUsed(rows), "here they do not")
    }

    @Test
    fun `a rider whose host is hidden still takes a line`() {
        // It is drawn where the host would have been rather than dropped with it, so the
        // line is spent either way.
        val averageOnly = WidgetRows.NONE.with(WidgetRows.Row.AVERAGE, true)

        assertEquals(1, WidgetFace.WIDE.linesUsed(averageOnly))
    }

    @Test
    fun `the merge buys the wide face a line the compact face spends`() {
        // The whole point of the split: four cells of width get a row back.
        assertTrue(
            WidgetFace.WIDE.linesUsed(WidgetFace.WIDE.defaults) <
                WidgetFace.COMPACT.linesUsed(WidgetFace.COMPACT.defaults),
        )
    }

    @Test
    fun `the faces that draw the average on its own line still move it`() {
        // Only the large face merges the two. On the others the average owns a line, so it
        // has a position and a handle like anything else.
        listOf(WidgetFace.COMPACT, WidgetFace.MINI).forEach { face ->
            assertTrue(face.attached.isEmpty(), "$face should attach nothing")
            assertTrue(
                WidgetRows.Row.AVERAGE in face.movable(WidgetRows()),
                "$face should let the average move",
            )
        }
    }

    @Test
    fun `the background fills its cell until asked not to`() {
        // The default has to leave every existing widget looking exactly as it did, so a
        // zero inset and an unset radius are the only defensible starting point.
        val defaults = WidgetAppearance()

        assertEquals(0f, defaults.effectiveInsetX)
        assertEquals(0f, defaults.effectiveInsetY)
        assertNull(defaults.effectiveCornerRadius, "the launcher should still own the corners")
    }

    @Test
    fun `insets and radius are clamped to what can be drawn`() {
        val absurd = WidgetAppearance(insetX = 500f, insetY = -20f, cornerRadius = 900f)

        assertEquals(WidgetAppearance.MAX_INSET, absurd.effectiveInsetX)
        assertEquals(0f, absurd.effectiveInsetY)
        assertEquals(WidgetAppearance.MAX_CORNER_RADIUS, absurd.effectiveCornerRadius)
    }

    @Test
    fun `an inset alone cannot move the background, which is why an offset exists`() {
        // The thing that made the setting necessary: a margin takes the same amount off
        // both sides, so however it is set the box stays centred in its cell.
        WidgetAppearance(insetY = 10f).let {
            assertEquals(it.insetTop, it.insetBottom)
        }

        val shifted = WidgetAppearance(insetY = 10f, offsetY = 4f)
        assertEquals(14f, shifted.insetTop)
        assertEquals(6f, shifted.insetBottom)
    }

    @Test
    fun `an offset within the margin moves without resizing`() {
        // What the user is actually after: same height, different place. Only true while
        // there is margin on the far side to move into.
        val centred = WidgetAppearance(insetY = 10f)
        val moved = WidgetAppearance(insetY = 10f, offsetY = 6f)

        assertEquals(centred.verticalPadding, moved.verticalPadding)
        assertTrue(moved.insetTop > centred.insetTop)
    }

    @Test
    fun `an offset past the margin pins to the edge and shortens`() {
        // There is no negative margin to borrow, so "further down than there is room for"
        // has to mean something. It pins and shrinks rather than stopping dead.
        val overshot = WidgetAppearance(insetY = 4f, offsetY = 20f)

        assertEquals(24f, overshot.insetTop)
        assertEquals(0f, overshot.insetBottom)
        assertTrue(overshot.verticalPadding > WidgetAppearance(insetY = 4f).verticalPadding)
    }

    @Test
    fun `a negative offset lifts the background`() {
        val lifted = WidgetAppearance(insetY = 8f, offsetY = -5f)

        assertEquals(3f, lifted.insetTop)
        assertEquals(13f, lifted.insetBottom)
    }

    @Test
    fun `the offset is clamped like everything else`() {
        assertEquals(
            WidgetAppearance.MAX_OFFSET,
            WidgetAppearance(offsetY = 900f).effectiveOffsetY,
        )
        assertEquals(
            -WidgetAppearance.MAX_OFFSET,
            WidgetAppearance(offsetY = -900f).effectiveOffsetY,
        )
        assertEquals(0f, WidgetAppearance().effectiveOffsetY)
    }

    @Test
    fun `a shorter background costs the content the room it took`() {
        // Insetting the background shrinks what the text is drawn inside, so the fitting
        // has to see it. Otherwise the widget would promise a size its own backdrop has no
        // room for, which is the overflow bug again by another route.
        val face = WidgetFace.COMPACT
        val rows = face.defaults

        val flush = FaceGeometry.drawnScale(face, rows, 1.4f, verticalPaddingDp = 0f)
        val inset = FaceGeometry.drawnScale(face, rows, 1.4f, verticalPaddingDp = 24f)

        assertTrue(inset < flush, "inset drew $inset, no smaller than $flush")
    }

    @Test
    fun `only the 1x1 rounds its figures by default`() {
        val appearance = WidgetAppearance()

        WidgetFace.entries.forEach { face ->
            val rounds = face == WidgetFace.MINI
            assertEquals(rounds, appearance.roundCurrentOn(face), "current on $face")
            assertEquals(rounds, appearance.roundPeakOn(face), "peak on $face")
        }
    }

    @Test
    fun `the two rounding switches move independently`() {
        // The whole reason there are two: a user who wants 2/7.4 rather than 2/7 has to be
        // able to say so without giving up the rounded reading beside it.
        val face = WidgetFace.LARGE
        val appearance = WidgetAppearance().mapFace(face) { it.copy(roundCurrent = true) }

        assertTrue(appearance.roundCurrentOn(face))
        assertTrue(!appearance.roundPeakOn(face), "the peak kept its own setting")

        // And the setting belongs to one face, not to all of them.
        assertTrue(!appearance.roundCurrentOn(WidgetFace.COMPACT))
    }

    private fun scaled(face: WidgetFace, scale: Float) = WidgetAppearance()
        .mapFace(face) { it.copy(textScale = scale) }

    /** All 128 combinations, for the checks that have to hold whatever is on disk. */
    private fun allRowSets(): List<WidgetRows> = (0 until 128).map { bits ->
        WidgetRows.Row.OPTIONAL.foldIndexed(WidgetRows.NONE) { index, rows, row ->
            rows.with(row, bits shr index and 1 == 1)
        }
    }
}
