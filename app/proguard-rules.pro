# Most of what this app needs is already supplied by the libraries' own consumer rules,
# which ship inside their artifacts and are applied automatically:
#
#   androidx.work        -keepnames class * extends ListenableWorker
#                        ...so WorkManager can instantiate RefreshWorker by name.
#   glance-appwidget     -keep public class * extends ActionCallback
#                        ...so Glance can instantiate RefreshAction by name. Note the rule
#                        says *public*: making RefreshAction internal would silently break
#                        tap-to-refresh in release builds only.
#   kotlinx.serialization  keeps generated serializers.
#
# Components named in AndroidManifest.xml — the three receivers and ConfigActivity — are
# kept by AGP without any rule here.

# Appearance settings are persisted by enum constant name, so those names are part of the
# storage format rather than an implementation detail. Obfuscating them would not fail the
# build or crash at runtime: it would quietly reset everyone's appearance settings the
# first time a shrunk build read back a value it no longer recognised.
#
# SourceId avoids this by persisting explicit slugs instead. These two could do the same,
# which would remove the dependency on this rule entirely.
-keep enum dev.guttermonk.openuv.core.ui.WidgetBackground { *; }
-keep enum dev.guttermonk.openuv.core.ui.WidgetTextTone { *; }
