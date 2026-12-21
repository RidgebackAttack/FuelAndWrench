# Garage – Server für Fuel & Wrench. Gebaut von .github/workflows/garage.yml aus `gradle :garage:installDist`.
FROM eclipse-temurin:21-jre
COPY build/install/garage /opt/garage
ENV PATH=/opt/garage/bin:$PATH
# Ohne eigenen Benutzer im Image: läuft als UID 1000, nicht als root
USER 1000:1000
EXPOSE 8080
ENTRYPOINT ["garage"]
