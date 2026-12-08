# openuv

An Android home-screen widget showing the UV index in large numbers, alongside the start
and stop times of the day's danger window and that window's peak and average.

Three key-free upstreams are supported so a dead primary can be failed over to a fallback
of your choosing. No API keys, no accounts, no secrets in the repo.

Four widget sizes: a 4×2 showing today's window, peak, average and WHO protection advice
with tomorrow below it; a 4×1 and a 2×1 sharing one layout; and a 1×1 showing today alone.
Tapping any of them opens the app, which shows the same forecast with a chart of the day.

## Building

```sh
nix develop            # JDK 17 + Gradle + Android SDK
nix develop .#core     # JDK 17 + Gradle only — enough for the tests below
```

All forecast logic lives in `:core` as plain Kotlin/JVM, so it tests without an Android
SDK, an emulator, or a device:

```sh
nix develop .#core --command gradle :core:test
```

`:app` is included in the build only when an Android SDK is visible. The Android Gradle
Plugin fails at configuration time without one, which would otherwise take `:core:test`
down with it.

## Installing

### From a release

Point [Obtainium](https://github.com/ImranR98/Obtainium) (or any GitHub-release installer) at
`https://github.com/guttermonk/openuv`. It reads the latest release and installs the APK
asset attached to it — so there must be a release with exactly one APK on it, or you get
"could not find a suitable release".

### From source, over USB

```sh
nix develop --command gradle :app:installDebug
```

Debug-signed, so it installs alongside anything else. Note that **the key which signs your
first install is the key you are stuck with**: Android refuses an upgrade signed by a
different key, so moving from a debug build to a release build later means uninstalling
first. If you intend to track releases, start with a release build.

## Cutting a release

Signing reads `keystore.properties` from the repo root — the same arrangement as Auxio and
Lawnchair, down to the four key names, so the convention carries across projects.

It is optional in the build. A clone without that file still runs `assembleRelease`, it just
produces `app-release-unsigned.apk`, which will not install. Making the keystore mandatory
would break the build for everyone who is not the maintainer.

The YubiKey is not involved. It signs the git commits and tags (`ed25519-sk`, FIDO2 over
SSH), but the APK signature schemes support only RSA and ECDSA and `apksigner` needs a
keystore rather than an SSH key — so APK signing is a separate key in a separate file. Using
the YubiKey here would mean its PIV applet, which needs a PC/SC daemon that FIDO2 does not.
Not worth the extra moving part.

### One-time

```sh
nix develop --command keytool -genkeypair -v \
  -keystore ~/Programs/github/keystores/openuv-release.jks \
  -alias openuv -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=openuv, O=guttermonk"
```

Then `keystore.properties` at the repo root (gitignored):

```properties
storeFile=/home/greg/Programs/github/keystores/openuv-release.jks
storePassword=…
keyAlias=openuv
keyPassword=…
```

`storeFile` is resolved through `rootProject.file()`, so an absolute path works and keeps the
key outside the working tree — gitignored is one `git add -f` away from published.

**Back the keystore up.** An APK signing key has no recovery path: lose it and every user has
to uninstall before they can take another update, because Android refuses an upgrade signed
by a different key.

### Per release

```sh
# bump versionCode and versionName in app/build.gradle.kts, then commit
nix develop --command gradle :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk openuv-0.1.0.apk
git tag -s v0.1.0 -m "openuv 0.1.0" && git push origin v0.1.0
gh release create v0.1.0 openuv-0.1.0.apk --title "openuv 0.1.0" --notes "…"
```

`versionCode` must increase every release or Android refuses the upgrade. Attach one APK per
release and name it meaningfully: installers pick assets by name, and two APKs on one
release is ambiguous.

## Sources

| Source | UV field | Series starts at | Notes |
| --- | --- | --- | --- |
| [Open-Meteo](https://open-meteo.com) | `uv_index` (cloud-adjusted) + clear-sky | **local midnight** | Preferred. Reports the location's own timezone. No headers required. |
| [currentuvindex.com](https://currentuvindex.com) | `uvi` | request time, with ~14h of `history` | History is merged to recover the morning. UTC only. |
| [MET Norway](https://api.met.no) | `ultraviolet_index_clear_sky` | **request time, no history** | Clear-sky only. Requires an identifying `User-Agent` with contact details. `complete`, not `compact`. |

**If you fork this, change the met.no User-Agent** in `UvGraph`. It carries this
repository's URL, which reaches the maintainer through issues and survives an address
change; leaving it on your own traffic misattributes it. The contact is the *application's*,
not the user's, on purpose — asking each user for an email would send their address to a
third party to look up a UV index, and would give MET someone who cannot change the app's
behaviour. `MetNoSource` rejects a User-Agent with no address or URL in it, so the chain
cannot be assembled in a non-compliant state.

Two things to know before relying on the fallback:

**The sources disagree.** Captured within minutes of each other for the same coordinates at
14:00 Sydney time, they read 9.15, 11.3 and 10.6. Open-Meteo forecast that day cloud-free —
its adjusted and clear-sky series are identical — so the spread is model disagreement, not
cloud handling. It straddles the 11.0 boundary, so failing over can repaint the widget from
*Very high* to *Extreme*. The widget always names the source it drew from.

**met.no cannot see the morning.** Its series begins at the request time and there is no
history endpoint, so an afternoon refresh genuinely cannot know when the window opened.
`DangerWindow.startClipped` reports this and the widget shows `≤ 14:00` rather than
asserting a start time it cannot support.

### Re-capturing the test fixtures

Parser tests run against real JSON so that upstream schema drift fails a test instead of
silently blanking the widget. To refresh them:

```sh
cd core/src/test/resources/fixtures

curl -s "https://api.open-meteo.com/v1/forecast?latitude=-33.87&longitude=151.21\
&hourly=uv_index,uv_index_clear_sky&timezone=auto&forecast_days=3" -o open-meteo-sydney.json

curl -s "https://api.open-meteo.com/v1/forecast?latitude=39.74&longitude=-104.99\
&hourly=uv_index,uv_index_clear_sky&timezone=auto&forecast_days=3" -o open-meteo-denver-winter.json

curl -s "https://currentuvindex.com/api/v1/uvi?latitude=-33.87&longitude=151.21" \
  -o currentuvindex-sydney.json

curl -s -H "User-Agent: openuv/0.1 you@example.com" \
  "https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=-33.87&lon=151.21" \
  -o met-no-sydney.json
```

The window assertions are tied to the captured values, so re-capturing means re-deriving
them. `Fixtures.capturedAt` records the instant the current set was taken.

## Fallback and cache

`SourceChain` tries each source in **exactly** the configured order and returns the first
success. Nothing is promoted for having better data or demoted for being clear-sky only —
you chose the order, and a chain that quietly reorders itself would make the widget's source
label a lie. Each source gets a 6-second budget, and every attempt is recorded so the widget
can show what happened.

A failure memo skips a source that failed within the last 15 minutes, saving a repeated
timeout when refreshes come in bursts. It is in-memory, so process death clears it — across a
half-hourly refresh it rarely applies, which is deliberate. Crucially it **cannot starve the
chain**: if every source is suppressed the memo is ignored and all are retried, since three
simultaneous upstream outages are far less likely than airplane mode or a captive portal.

`UvRepository` joins the chain to the cache. The widget renders from whatever it returns and
never from a live fetch, which is what stops it going blank — a failed refresh leaves the
last good forecast on screen with its age showing. `load()` serves a cache younger than 30
minutes without any network at all, so a resize or a reboot does not cost three HTTP
requests.

The cache stores the coordinates it was fetched for. Without that, switching the widget from
Denver to Sydney would render Denver's numbers under Sydney's name — plausible-looking and
completely wrong. A cached forecast whose series no longer reaches the present is treated as
expired rather than merely old, since it cannot report a current reading however recently it
was written.

## The app

Opening OpenUV shows the forecast, not its preferences: the current reading in its band
colour, the WHO advice for it, today's danger window with peak and average, tomorrow's, and
which source answered and how long ago.

Above those sits a chart of the day's UV against time. Its fill is a vertical gradient
through the WHO band colours, so the curve is coloured by the danger it represents **at every
height** rather than by one colour taken from its peak — a morning that climbs out of Low and
back reads as exactly that. The danger window is shaded, the protection threshold is a dashed
rule, and a marker sits on the curve at the current hour. The chart spans first light to last
rather than midnight to midnight, since most of a day is zero and plotting it would spend the
width on a flat line.

All of the positional arithmetic — where the span starts, how high the axis reaches, which
band belongs at which height — is `DayChart` in `:core`, so the decisions that can be wrong
are the ones under test. The canvas only multiplies fractions by its own size.

Settings are reached from the top bar.

## The four widgets

| | Cells | Face | Rows | Shows by default |
| --- | --- | --- | --- | --- |
| **UV index** | 4×2, resizable to 2×1 | Large | all six | Number, band, protection advice, `8:34 → 17:58`, peak and average, tomorrow, and a footer naming the source and its age |
| **UV index (wide)** | 4×1, fixed width | Wide | pick 4 lines | Number, band, `8:34 → 17:58 · avg 0.9`, footer |
| **UV index (compact)** | 2×1, resizable | Compact | pick 4 lines | Number, band, `8am–6pm`, average, footer |
| **UV index (minimal)** | 1×1, fixed | Minimal | pick 2 of 3 | Number, `8–18`, `9.4 ⌀6.9` |

The 4×1 and the 2×1 are the same single cell tall, so they share a budget and a four-line
limit — but they are **separate configurations**, because the 4×1 draws the average on the
window's line and that changes how many lines there are, which is exactly what the limit and
the drag order describe. One settings group could not honestly say "two rows" for one and
"one" for the other.

Divergences that change only what a line *says* — real times instead of rounded hours,
tomorrow with its peak — stay derived from the measured width, since nothing in the settings
describes those. And the face a widget draws follows **its shape on screen**, not the provider
that placed it: all of them can be dragged across the lines between shapes, and one that kept
drawing the layout its provider was named for would be reading settings for something else.

Rows are configured **per widget**, because a single shared list could only ever be honoured
by the largest — a global switch reading "Protection advice: on" while the 1×1 quietly
ignored it was worse than not offering the choice at all. Each one's defaults are what it has
always drawn, so nothing changes until you change it. Rows can also be **dragged into any
order**, which the compact and minimal faces honour exactly; on the large face the band name
sits beside the number rather than on a line of its own, and the window times share a line
with the peak, so those two positions are the only ones it cannot take literally.

The caps are what make that safe. Rows differ in height, so a count is only a proxy — but it
is the one you can see and reason about, and it keeps the result legible rather than fitting
everything at once and shrinking it all to 8sp. Showing *fewer* than the cap buys larger
text, since the height budget is fixed and a shorter list divides into it further; the
settings screen names the size the widget will really draw at whenever that is below the one
you asked for.

Four providers rather than size buckets of one, because `minWidth`/`minHeight` are declared
per provider: a widget whose minimum is 4×2 can never be resized down to one cell. All four
read the same cache through the same presenter, so they cannot disagree, and every refresh
redraws **all** of them — redrawing only one is the easy bug, and it leaves the others
looking broken.

The 1×1 has no room for the footer, so staleness shows as a desaturated number plus a corner
dot — severity reads from hue, age from saturation. A one-character source initial appears
there **only when a non-primary source served**. Normally it is absent, because normally the
reading came from your first choice; it turns up exactly when the number came from somewhere
that might read two UV points differently.

Tapping a widget opens the app. Refreshing is handled by the adaptive schedule described
below, and by the app's own Refresh button, which redraws every widget with it.

## Refreshing

The shape of the day does the scheduling, rather than a fixed interval:

| When | Next wake |
| --- | --- |
| Inside the danger window | 30 minutes |
| Before it opens | sleeps until 20 minutes before the start |
| After it closes, or no window today | aims at the next day's window |
| Nothing crossing the threshold in range | the ceiling |

The **ceiling is 2 h 30 m, derived from the staleness threshold** rather than chosen for
battery. Sleeping straight through to dawn would be cheaper, but the forecast would cross
into `STALE` overnight and the widget would greet you dimmed and amber-footed first thing in
the morning, reporting a problem that does not exist. A test asserts the ceiling stays below
`UvRepository.DEFAULT_STALE_AFTER` so retuning one cannot silently break the other.

Two pieces of work, for two reasons. The **adaptive** one-time request reschedules itself,
which is what lets each wake be timed from the actual forecast. A self-rescheduling chain
has exactly one failure mode and it is fatal — drop a single link and it never runs again —
so a plain **periodic backstop** runs every six hours and re-seeds it. Both run the same
worker, so a backstop run naturally restarts the chain.

Scheduling is (re)seeded when a widget is added, when settings are saved, and on a manual
refresh. It is cancelled only when **every** provider has zero instances: `onDisabled` fires
when the last instance of *one* provider goes away, so cancelling there would stop refreshing
the others while they are still on the home screen.

`updatePeriodMillis` stays `0`. Its floor is 30 minutes, it fires unreliably, and it carries
no network guarantee.

## Configuration

`ConfigActivity` is both the app's entry point and the widget configuration activity. It
offers:

- **Location** — either a fixed place found through Open-Meteo's key-free geocoding, or
  "follow my location". Search results show their **timezone**, because that is what
  distinguishes them: "Denver" returns five real places across four zones, and the one in
  Pennsylvania is `America/New_York`. The chosen place stores its own zone rather than
  inheriting the device's, which would compute the window against the wrong day boundary.
- **Fallback order** — move each source up or down. Caveats are labelled inline, so putting
  met.no first visibly warns `clear-sky only · no morning data`.
- **Protection threshold** — UV 1.0 to 8.0 in halves, defaulting to WHO's 3.0.

Changing the location does not need to clear the forecast cache: the cache records the
coordinates it was fetched for, so a new location already reads as a miss and refetches.

The app-widget result contract matters on API 30 and below, where a provider declaring
`android:configure` is *required* to confirm placement — the launcher only adds the widget
once the activity returns `RESULT_OK` with the widget id. From API 31 the providers also
declare `configuration_optional`, so the widget appears first and this screen becomes a
reconfiguration step.

### A version pin worth knowing about

The Compose BOM is held at **2026.06.01**. Later releases ship Compose UI 1.12+, which
declares `minCompileSdk=37`, and 2026.11.01 onwards additionally requires AGP 9.1. Moving
past this pin means migrating the whole toolchain (AGP 9, Gradle 9, a newer SDK platform in
`flake.nix`), not bumping a number.

The debug APK is ~15 MB, most of it unshrunk Compose. Enabling R8 for release would cut that
substantially — see the note on `isMinifyEnabled` in `app/build.gradle.kts` for why it is
still off.

## Danger window

The window is the **envelope** between the first and last time UV meets the threshold
(default 3.0, WHO's "Moderate" boundary), not the longest contiguous run above it: midday
cloud can push UV below 3 for an hour without making that hour safe to spend uncovered.

- Crossings are linearly interpolated between samples, so an hourly grid yields `08:34`.
- The peak is refined by a parabola through the maximum sample and its neighbours, since an
  hourly grid can miss solar noon by up to 30 minutes. Suppressed when the neighbours are
  unevenly spaced, as met.no's series becomes after about three days.
- The average is time-weighted (trapezoidal), not the mean of the samples, because cadence
  is not uniform across sources.
- Days are sliced midnight-to-next-midnight, not start + 24h: a spring-forward local day is
  23 hours long and a fall-back one is 25.
- The 1×1 widget's hour-rounded view rounds **outward**. Reporting that protection ends at
  15:00 when it really ends at 15:18 causes a burn; reporting 16:00 costs a little
  unnecessary sunscreen.

## Licence

**GPL-3.0-or-later.** Full text in [LICENSE](LICENSE).

```
openuv — an Android UV index widget
Copyright (C) 2026 guttermonk

This program is free software: you can redistribute it and/or modify it under
the terms of the GNU General Public License as published by the Free Software
Foundation, either version 3 of the License, or (at your option) any later
version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY
WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
PARTICULAR PURPOSE. See the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with
this program. If not, see <https://www.gnu.org/licenses/>.
```

Forecast data is **not** covered by this licence. Each upstream sets its own terms, and some
require attribution when the data is redistributed — see the links in [Sources](#sources)
before building anything on top of this.
