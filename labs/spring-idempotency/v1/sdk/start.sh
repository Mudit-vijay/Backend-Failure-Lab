#!/bin/sh
set -eu
exec java -Xmx256m -XX:ActiveProcessorCount=2 -XX:+DisableAttachMechanism \
  -jar /tmp/project/target/lab.jar > /tmp/application.log 2>&1
