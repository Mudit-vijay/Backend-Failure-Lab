# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-jammy
ARG BFL_BASE_SHA256
ARG BFL_LAB_ID=spring-idempotency-v1
LABEL bfl.lab=${BFL_LAB_ID} bfl.sdk-schema=1 bfl.base-sha256=${BFL_BASE_SHA256}
ADD sdk/.tooling/apache-maven-3.9.9-bin.tar.gz /opt/
COPY base/ /opt/bfl/base/
COPY sdk/build.sh sdk/start.sh /opt/bfl/
COPY sdk/Probe.java /opt/bfl/probe/Probe.java
RUN chmod 755 /opt/bfl/build.sh /opt/bfl/start.sh \
    && javac -d /opt/bfl/probe /opt/bfl/probe/Probe.java \
    && MAVEN_OPTS='-Xmx384m -XX:ActiveProcessorCount=2' /opt/apache-maven-3.9.9/bin/mvn \
       -B -ntp -f /opt/bfl/base/pom.xml -Dmaven.repo.local=/opt/bfl/m2 -Dmaven.test.skip=true package \
    && rm -rf /opt/bfl/base/target \
    && chmod -R a+rX /opt/bfl
USER 1000:1000
CMD ["sleep", "300"]
