# ---- build stage ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
# Maven Central sometimes answers "429 Too Many Requests" to shared build machines: this helper switches mirrors.
COPY docker/mvn-retry.sh /usr/local/bin/mvn-retry
RUN sed -i 's/\r$//' /usr/local/bin/mvn-retry && chmod +x /usr/local/bin/mvn-retry
COPY pom.xml .
RUN mvn-retry dependency:go-offline
COPY src ./src
# tests run in CI, not in the image build: skipping them also avoids downloading the test libraries
RUN mvn-retry -Dmaven.test.skip=true package

# ---- run stage ----
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/tomato-live.jar app.jar
EXPOSE 8080
# C1-only JIT: on a 0.1 CPU the optimising compiler steals more CPU than it gives back
ENV JAVA_OPTS="-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:MaxRAMPercentage=65 -Xss512k"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
