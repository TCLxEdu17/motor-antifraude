# Imagem JVM. Gere o pacote antes: mvn -DskipTests package
# Alternativa para produção: imagem nativa (GraalVM) para subir em milissegundos e usar menos memória.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/quarkus-app/lib/ ./lib/
COPY target/quarkus-app/*.jar ./
COPY target/quarkus-app/app/ ./app/
COPY target/quarkus-app/quarkus/ ./quarkus/
EXPOSE 8080
USER 1001
ENTRYPOINT ["java", "-XX:+UseZGC", "-XX:+ZGenerational", "-XX:MaxRAMPercentage=75", "-jar", "quarkus-run.jar"]
