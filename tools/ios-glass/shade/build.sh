#!/bin/sh
# Builds dist/ios-glass.jar: the glass and its libraries, shrunk by R8 and moved under app.morphe.iosglass.lib.
set -e
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-/home/claude/sdk}
R8="java -cp $SDK/build-tools/37.0.0/lib/d8.jar com.android.tools.r8.R8"
LIB=$SDK/platforms/android-37.2/android.jar
GRADLE=${GRADLE:-gradle}
$GRADLE :bundle:collectClasses :bundle:collectRules --no-daemon -q
cat bundle/build/glass-rules/*.pro > shade/consumer.pro
rm -rf shade/out && mkdir -p shade/out
$R8 --classfile --release --lib $LIB --pg-conf shade/keep.pro --pg-conf shade/consumer.pro \
    --output shade/out/shrunk.jar bundle/build/glass-classes/*.jar > shade/out/r8.log 2>&1
$GRADLE :shade:shadowJar --no-daemon -q
# The service loaders do not work in an extension: the loader of the main dispatcher is replaced.
rm -rf shade/out/patch && mkdir -p shade/out/patch
javac --release 11 -nowarn -cp shade/dist/ios-glass.jar -d shade/out/patch $(find shade/patch -name '*.java')
(cd shade/out/patch && jar uf ../../dist/ios-glass.jar $(find . -name '*.class'))
