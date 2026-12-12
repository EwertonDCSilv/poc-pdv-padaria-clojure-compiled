#!/bin/sh
# Executado no estágio Maven com o POM e o lock do classpath em /deps.
set -eu

grep -Fx "# pom-sha256 $(sha256sum pom.xml | cut -d ' ' -f 1)" deps.lock
mvn -B -ntp -C org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies \
    -DincludeScope=runtime -Dmdep.useRepositoryLayout=true -DoutputDirectory=/repositorio
mkdir /jars
awk 'NF && $1 !~ /^#/ {print $2 "  /repositorio/" $1}' deps.lock > /checksums
sha256sum -c /checksums
while read -r soma jar; do cp "$jar" /jars/; done < /checksums
