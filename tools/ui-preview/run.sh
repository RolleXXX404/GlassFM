#!/bin/bash
# Стенд интерфейса Glass FM: экраны под Compose Desktop → PNG, без телефона и без Gradle.
#
# Экраны — настоящие (компилируются из исходников модулей), данные — образцы из src/harness.
# На хосте нет ThumbnailUtils и датчиков, миниатюры и повороты для ролика задаёт стенд.
#
#   tools/ui-preview/run.sh                         # все сценарии → .cache/png/*.png
#   tools/ui-preview/run.sh list grid               # выбранные
#   tools/ui-preview/run.sh --no-compile list       # без перекомпиляции
#   tools/ui-preview/run.sh --check                 # нажатия и блики
#   tools/ui-preview/run.sh --editor-bench          # открытие HTML и первый кадр редактора
#   tools/ui-preview/run.sh --readme                # обложка и экраны для docs/images
#   tools/ui-preview/run.sh --no-compile --motion   # последовательность PNG для ролика
#
# Сводный лист: python3 tools/ui-preview/montage.py лист.png 0.4 a.png b.png
set -e
H=$(cd "$(dirname "$0")" && pwd)
P=$(cd "$H/../.." && pwd)
C=${UI_PREVIEW_CACHE:-$H/.cache}
export UI_PREVIEW_CACHE=$C
mkdir -p "$C"

# 1. Compose Desktop — один раз; кеш загрузок берётся у стенда FabCalc, если он есть.
COMPOSE=1.13.0
SKIKO=0.156.1
if [ ! -f "$C/cp.final" ] || ! grep -Fq "/org.jetbrains.compose.ui/ui-desktop-$COMPOSE.jar" "$C/cp.final" ||
   ! grep -Fq "/skiko-awt-runtime-linux-arm64-$SKIKO.jar" "$C/cp.final"; then
  FAB=${FABCALC_PREVIEW_CACHE:-$HOME/projects/FabCalc/tools/ui-preview/.cache}
  if [ -d "$FAB/http" ] && [ ! -d "$C/http" ]; then cp -r "$FAB/http" "$C/http"; fi
  python3 "$H/resolve.py" \
    "org.jetbrains.compose.ui:ui-desktop:$COMPOSE" "org.jetbrains.compose.foundation:foundation-desktop:$COMPOSE" \
    "org.jetbrains.compose.material3:material3-desktop:$COMPOSE" "org.jetbrains.compose.runtime:runtime-desktop:$COMPOSE" \
    org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2 org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm:1.10.2 \
    "org.jetbrains.skiko:skiko-awt-runtime-linux-arm64:$SKIKO" \
    > "$C/resolved.txt"
  python3 - "$C" <<'PY'
import os, re, sys
C = sys.argv[1]
junk = ('guava', 'failureaccess', 'listenablefuture', 'reactor', 'rxjava', 'byte-buddy', 'config-', 'jna-platform',
        'kotlinx-coroutines-android', 'kotlinx-coroutines-debug', 'kotlinx-coroutines-guava', 'javafx', 'jdk8', 'jdk9',
        'play-services', 'reactive', 'rx2', 'rx3', 'slf4j', 'serialization', 'okio',
        'kotlinx-datetime', 'kotlinx-io', 'support-annotations', 'jspecify', 'kotlin-stdlib')
best = {}
for p in open(os.path.join(C, 'resolved.txt')).read().splitlines():
    b = os.path.basename(p)
    if any(j in b for j in junk): continue
    m = re.match(r'(.+?)-(\d[\w.\-]*)\.jar$', b)
    name, ver = (m.group(1), m.group(2)) if m else (b, '0')
    key = tuple(int(x) if x.isdigit() else 0 for x in re.split(r'[.\-]', ver))
    module = (os.path.dirname(p), name)
    if module not in best or key > best[module][0]: best[module] = (key, p)
open(os.path.join(C, 'cp.final'), 'w').write(':'.join(v[1] for v in best.values()))
PY
fi

# 2. Roboto — как на Android, чтобы переносы строк совпадали с телефонными.
if [ ! -f "$C/fonts/Roboto-Regular.ttf" ]; then
  FAB=${FABCALC_PREVIEW_CACHE:-$HOME/projects/FabCalc/tools/ui-preview/.cache}
  mkdir -p "$C/fonts"
  if [ -f "$FAB/fonts/Roboto-Regular.ttf" ]; then
    cp "$FAB"/fonts/*.ttf "$C/fonts/"
  else
    curl -sL -o "$C/fonts/roboto.zip" https://github.com/googlefonts/roboto-2/releases/download/v2.138/roboto-unhinted.zip
    (cd "$C/fonts" && unzip -o -q roboto.zip && rm -rf __MACOSX roboto.zip)
  fi
fi
cat > "$C/fonts/fonts.conf" <<XML
<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
<fontconfig>
  <dir>$C/fonts</dir>
  <include ignore_missing="yes">/etc/fonts/fonts.conf</include>
  <alias binding="strong"><family>sans-serif</family><prefer><family>Roboto</family></prefer></alias>
  <alias binding="strong"><family>Noto Sans</family><prefer><family>Roboto</family></prefer></alias>
  <alias binding="strong"><family>DejaVu Sans</family><prefer><family>Roboto</family></prefer></alias>
  <cachedir>$C/fonts/cache</cachedir>
</fontconfig>
XML

CP=$(cat "$C/cp.final")
KL=$(dirname "$(dirname "$(readlink -f "$(which kotlinc)")")")/lib

# Старые классы могут обращаться к уже удалённым перегрузкам Compose.
compile=true
if [ "$1" = "--no-compile" ]; then
  shift
  if [ -f "$C/classes/harness/MainKt.class" ] && cmp -s "$C/cp.final" "$C/classes/.classpath"; then
    compile=false
  fi
fi
if [ "$compile" = true ]; then
  # 3. Исходники: модель, файловый слой, оформление, экраны без Android и сам стенд.
  #    Модели представления и Android-обвязка (Route, ViewModel обозревателя) в стенд не входят.
  B=$P/feature/browser/src/main/kotlin/app/glassfm/feature/browser
  {
    find "$P/core/model/src/main" "$P/core/fs/src/main" "$P/core/designsystem/src/main" -name '*.kt'
    echo "$P/core/archive/src/main/kotlin/app/glassfm/core/archive/ArchiveFormat.kt"
    for f in WorkspaceState Titles Gestures FileGlyph FileViews PaneView TopBars Bars PlacesPanel Dialogs Recovery RecoveryFiles StorageReview FavoriteFiles DuplicateScreen ServerDialog DiscoverSheet Keys WorkspaceScreen; do echo "$B/$f.kt"; done
    find "$P/feature/analytics/src/main" "$P/feature/editor/src/main" "$P/feature/settings/src/main" -name '*.kt'
    # Просмотр — кроме android/ (декодеры, плеер, PDF — только на устройстве).
    find "$P/feature/viewer/src/main" -name '*.kt' -not -path '*/android/*'
    find "$H/src" -name '*.kt'
  } > "$C/sources.txt"
  rm -rf "$C/classes"
  if ! JAVA_OPTS=${KC_JAVA_OPTS:--Xmx2g} kotlinc -jvm-target 17 -Xplugin="$KL/compose-compiler-plugin.jar" \
    -cp "$CP" -d "$C/classes" @"$C/sources.txt" >"$C/compile.log" 2>&1; then
    cat "$C/compile.log" >&2
    exit 1
  fi
  cp "$C/cp.final" "$C/classes/.classpath"
fi

# 4. Рендер. Сохраняем ненулевой код Java при упавшей проверке или исключении Compose.
set -o pipefail
FONTCONFIG_FILE=$C/fonts/fonts.conf java -Xmx1g -Djava.awt.headless=true -Dfile.encoding=UTF-8 \
  -Dout="$C/png" -Dproject="$P" -cp "$C/classes:$CP:$KL/kotlin-stdlib.jar" harness.MainKt "$@" 2>&1 | grep -v " DEBUG "
