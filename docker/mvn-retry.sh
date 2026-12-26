#!/bin/sh
# Runs Maven, and when the download server refuses (for example "429 Too Many Requests" for a shared build
# machine) tries the next public mirror of Maven Central instead of hammering the same one.
# Usage: mvn-retry <maven arguments>
PAUSE_SHORT="${MVN_RETRY_PAUSE_SHORT:-5}"
PAUSE_LONG="${MVN_RETRY_PAUSE_LONG:-20}"
MIRRORS="https://maven-central.storage-download.googleapis.com/maven2 https://maven.aliyun.com/repository/central https://repo1.maven.org/maven2 https://repo.maven.apache.org/maven2"

for round in 1 2 3; do
  for url in $MIRRORS; do
    # the mirror id stays the same for every URL, so artifacts downloaded earlier are still reused
    cat > /tmp/settings.xml <<XML
<settings>
  <mirrors>
    <mirror>
      <id>central-mirror</id>
      <mirrorOf>central</mirrorOf>
      <url>$url</url>
    </mirror>
  </mirrors>
</settings>
XML
    echo ">>> Maven attempt via $url (round $round)"
    if mvn -B -q -s /tmp/settings.xml -Dmaven.wagon.http.retryHandler.count=3 "$@"; then
      exit 0
    fi
    sleep "$PAUSE_SHORT"
  done
  sleep "$PAUSE_LONG"
done
echo ">>> Maven failed on every mirror"
exit 1
