# Glibc-based on purpose: Gradle downloads the official Node build, which does not run on Alpine.
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
# Node needs libatomic, which the image does not have.
RUN apt-get update \
    && apt-get install -y --no-install-recommends libatomic1 \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.gradle \
    --mount=type=cache,target=/root/.npm \
    ./gradlew --no-daemon :app:bootJar
# Libraries change rarely, so they get their own image layer.
RUN java -Djarmode=tools -jar app/build/libs/app-*.jar extract --layers --destination /layers \
    && mv /layers/application/app-*.jar /layers/application/app.jar

FROM eclipse-temurin:25.0.5.1_2-jre-alpine
# Security fixes that are newer than the base image. Docker caches this layer, only a build with
# --no-cache looks for newer ones.
RUN apk upgrade --no-cache
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/application/ ./
USER app
EXPOSE 8080
# Exec form: Java is process 1, gets SIGTERM and closes the open streams.
ENTRYPOINT ["java", "-jar", "app.jar"]
