# This file is deliberately almost empty. What the app needs is already supplied by the
# libraries' own consumer rules, which ship inside their artifacts and apply automatically:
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
#
# Nothing in this app is persisted by class or constant name. Settings that outlive a
# build store explicit slugs instead (SourceId.slug, WidgetBackground.slug,
# WidgetTextTone.slug), so obfuscation cannot change what is written to disk and no keep
# rule stands between a release build and someone's saved configuration.
