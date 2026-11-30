# syntax=docker/dockerfile:1
FROM alpine:3.23 AS base
ENTRYPOINT ["/usr/local/bin/minio"]

FROM base AS minio-amd64
ADD --chmod=0755 --checksum=sha256:53e2a2cb16c5366ea6fbbc479c19ddb4c6a0948273e752f740fb1fbf27bb817c https://github.com/minio/minio/releases/download/RELEASE.2025-04-22T22-12-26Z/minio.linux-amd64.RELEASE.2025-04-22T22-12-26Z /usr/local/bin/minio

FROM base AS minio-arm64
ADD --chmod=0755 --checksum=sha256:6c2f3142c94240206123177f4ba1e360daa5d1e0a4962e90757ef4f92c3ab57c https://github.com/minio/minio/releases/download/RELEASE.2025-04-22T22-12-26Z/minio.linux-arm64.RELEASE.2025-04-22T22-12-26Z /usr/local/bin/minio

FROM minio-${TARGETARCH}
