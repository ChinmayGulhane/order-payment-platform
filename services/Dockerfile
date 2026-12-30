FROM eclipse-temurin:25.0.5.1_2-jdk AS build
WORKDIR /src
COPY . .
ARG SERVICE
RUN ./mvnw -B -ntp -pl "$SERVICE" -am package -DskipTests \
 && java -Djarmode=tools -jar "$SERVICE"/target/"$SERVICE"-*.jar extract --layers --destination /out \
 && mv /out/application/"$SERVICE"-*.jar /out/application/app.jar

FROM eclipse-temurin:25.0.5.1_2-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=build /out/dependencies/ ./
COPY --from=build /out/spring-boot-loader/ ./
COPY --from=build /out/snapshot-dependencies/ ./
COPY --from=build /out/application/ ./
USER app
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]
