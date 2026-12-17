FROM gradle:9.4.1-jdk25 AS build
WORKDIR /src
COPY settings.gradle.kts build.gradle.kts ./
COPY payments-api payments-api
COPY provider-simulator provider-simulator
RUN gradle --no-daemon :payments-api:bootJar :provider-simulator:installDist

FROM eclipse-temurin:25-jre-alpine AS runtime
RUN adduser -D app
USER app
WORKDIR /app

FROM runtime AS provider-simulator
COPY --from=build /src/provider-simulator/build/dist ./
CMD ["bin/provider-simulator"]

FROM runtime AS payments-api
COPY --from=build /src/payments-api/build/libs/app.jar ./
CMD ["java", "-jar", "app.jar"]
