# Garage – Server für Fuel & Wrench. Gebaut von .github/workflows/garage.yml aus `gradle :garage:installDist`.
FROM eclipse-temurin:21-jre
# Texterkennung für Bons; die Sprachmodelle bringt die Installation selbst mit
RUN apt-get update && apt-get install -y --no-install-recommends tesseract-ocr && rm -rf /var/lib/apt/lists/*
COPY build/install/garage /opt/garage
ENV TESSDATA_PREFIX=/opt/garage/tessdata
ENV PATH=/opt/garage/bin:$PATH
# Ohne eigenen Benutzer im Image: läuft als UID 1000, nicht als root
USER 1000:1000
EXPOSE 8080
ENTRYPOINT ["garage"]
