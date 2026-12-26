# ---- build stage ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
# Maven Central sometimes answers "429 Too Many Requests" to shared build machines, so retry with a pause.
RUN for i in 1 2 3 4 5 6; do \
      mvn -B -q -Dmaven.wagon.http.retryHandler.count=5 dependency:go-offline && exit 0; \
      echo "Maven download failed (attempt $i), retrying in 30s"; sleep 30; \
    done; exit 1
COPY src ./src
# tests run in CI, not in the image build: skipping them also avoids downloading the test libraries
RUN for i in 1 2 3 4 5 6; do \
      mvn -B -q -Dmaven.test.skip=true -Dmaven.wagon.http.retryHandler.count=5 package && exit 0; \
      echo "Maven build failed (attempt $i), retrying in 30s"; sleep 30; \
    done; exit 1

# ---- run stage ----
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/tomato-live.jar app.jar
EXPOSE 8080
# C1-only JIT: on a 0.1 CPU the optimising compiler steals more CPU than it gives back
ENV JAVA_OPTS="-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:MaxRAMPercentage=65 -Xss512k"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
