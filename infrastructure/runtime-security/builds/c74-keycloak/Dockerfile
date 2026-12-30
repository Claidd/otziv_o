FROM scratch AS brotli
ADD --checksum=sha256:cd0ac4425d2c8449723c93d66ec4379faf1093eb6609ede83e49947f90a772e8 https://repo.maven.apache.org/maven2/com/aayushatharva/brotli4j/brotli4j/1.24.0/brotli4j-1.24.0.jar /brotli4j-1.24.0.jar
ADD --checksum=sha256:49e5c5bcefb2d4247d3a2859d15ae90086b4c4089e08f2a560b8ac011e61ab06 https://repo.maven.apache.org/maven2/com/aayushatharva/brotli4j/native-linux-x86_64/1.24.0/native-linux-x86_64-1.24.0.jar /native-linux-x86_64-1.24.0.jar
ADD --checksum=sha256:2fee8a977d617c4904f3260eca8a294927ec5364026478f82014484e96e8bfa5 https://repo.maven.apache.org/maven2/com/aayushatharva/brotli4j/service/1.24.0/service-1.24.0.jar /service-1.24.0.jar

FROM ghcr.io/claidd/otziv-security@sha256:df30b76360ce8b273f7076a7ff3f545895daf01a57be017ee4e4fdddd1182fe7
# Quarkus indexes the original paths. The JAR metadata and contents are 1.24.0.
COPY --chown=1000:0 --chmod=0644 --from=brotli /brotli4j-1.24.0.jar /opt/keycloak/lib/lib/main/com.aayushatharva.brotli4j.brotli4j-1.23.0.jar
COPY --chown=1000:0 --chmod=0644 --from=brotli /native-linux-x86_64-1.24.0.jar /opt/keycloak/lib/lib/main/com.aayushatharva.brotli4j.native-linux-x86_64-1.23.0.jar
COPY --chown=1000:0 --chmod=0644 --from=brotli /service-1.24.0.jar /opt/keycloak/lib/lib/main/com.aayushatharva.brotli4j.service-1.23.0.jar
RUN --network=none /opt/keycloak/bin/kc.sh --version | grep -F "26.7.3"
