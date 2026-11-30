#!/bin/sh
set -eu
mkdir -p /tmp/project
cp -R /work/. /tmp/project/
cd /tmp/project
export MAVEN_OPTS='-Xmx256m -XX:ActiveProcessorCount=2'
exec /opt/apache-maven-3.9.9/bin/mvn -o -B -ntp -Dmaven.repo.local=/opt/bfl/m2 -Dmaven.test.skip=true package
