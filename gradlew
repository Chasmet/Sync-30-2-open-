#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ ! -f gradle/wrapper/gradle-wrapper.jar ]; then
  command -v gradle >/dev/null || { echo 'Install Gradle 8.7 to bootstrap the official wrapper.' >&2; exit 1; }
  exec gradle "$@"
fi
exec java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain "$@"
