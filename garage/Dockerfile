# Garage – Server für Fuel & Wrench. Gebaut von .github/workflows/garage.yml aus `gradle :garage:installDist`.
FROM eclipse-temurin:21-jre
# Texterkennung für Bons; die Sprachmodelle bringt die Installation selbst mit
RUN apt-get update && apt-get install -y --no-install-recommends tesseract-ocr curl && rm -rf /var/lib/apt/lists/*
COPY build/install/garage /opt/garage
ENV TESSDATA_PREFIX=/opt/garage/tessdata
ENV PATH=/opt/garage/bin:$PATH
# Ohne eigenen Benutzer im Image: läuft als UID 1000, nicht als root
USER 1000:1000
EXPOSE 8080
# Zeigt „docker compose ps“, ob Garage samt Datenbank antwortet
HEALTHCHECK --interval=60s --timeout=10s --start-period=60s CMD curl -fsS "http://localhost:${GARAGE_PORT:-8080}/health" || exit 1
ENTRYPOINT ["garage"]
