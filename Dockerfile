# KnowledgeBase — container image for the MCP surface (stdio and streamable-HTTP).
#
#   podman build -t knowledgebase .
#   podman run -p 8080:8080 -e KB_AUTH_TOKEN=$(openssl rand -hex 24) -v kb-data:/data knowledgebase
#
# Design notes (why it looks like this):
#   * TWO STAGES. The first resolves the dependency graph once (Docker caches it), the second
#     carries a JRE, the resolved classpath and the source — no Clojure CLI, no build tooling,
#     no network at run time.
#   * THE CLASS PATH IS IMAGE-LOCAL AND NON-ROOT-READABLE. `clojure -Spath` records absolute jar
#     paths under the deps stage's /root/.m2 (mode 700, unreadable by uid 1000), so the tree is
#     copied to /app/.m2 and the recorded classpath is rewritten in the same step. The image NEEDS
#     a non-root user (deploy/k8s.yaml asserts runAsNonRoot), so making the jars readable is the
#     fix — not dropping USER 1000.
#   * THE MODEL DIRECTORY EXISTS IN BOTH MODES. With WITH_EMBEDDING=0 it is EMPTY, and the server
#     resolves no model and degrades to the lexical leg, SAYING SO (:degraded) — the directory is
#     absent-but-loadable, which is what makes the runtime COPY valid in both modes. With
#     --build-arg WITH_EMBEDDING=1 the repository's own provisioner fetches the pinned artifacts,
#     sha256-verifies them and writes the policy, and the cache is baked in. Provisioning needs the
#     project's sources and the script INSIDE this stage (a build stage is not a developer
#     checkout), so both are copied here; the runtime stage reuses the same copy.
#   * THE COSMOS IS A VOLUME. A cosmos is derived state (docs/DOGFOOD.md): the image ships the code,
#     the operator supplies the data at /data/cosmos.edn. With no cosmos the server serves an EMPTY
#     universe, which is a valid start — every write tool works, nothing is read.
#   * A non-loopback bind is REFUSED without KB_AUTH_TOKEN, by design (SECURITY.md): the image
#     defaults to 0.0.0.0 for the container, so the token is required to start.
#   * THE BASE IMAGES ARE PINNED BY MULTI-ARCH INDEX DIGEST (tag kept for readability) — a tag
#     can be re-pushed, a digest cannot, and the INDEX digest keeps `--platform` builds working
#     (a platform-manifest digest would silently narrow the image to this host). Resolved on
#     2026-10-18 on a host that builds both modes; to move a pin, resolve the new index digest
#     with `podman manifest inspect docker.io/library/<image>:<tag>` and bump BOTH the tag and the
#     digest here — the tag is a comment for the reader, the digest is what is built.
FROM docker.io/library/clojure:temurin-21-tools-deps@sha256:afee6065356d953f9d9243133602ad962930ebb00130302d8c4a6b027afdf57c AS deps
WORKDIR /app
COPY deps.edn build.clj ./
# resolve the dependency graph for the :mcp alias (and the drivers' plain classpath), then record a
# classpath that points at the image-local copy of the jar tree rather than /root/.m2
RUN clojure -P -M:mcp \
 && clojure -Spath -M:mcp | sed 's#/root/\.m2#/app/.m2#g' > /app/classpath.txt \
 && cp -a /root/.m2 /app/.m2

# the provisioner runs THROUGH the project's own classpath, so the sources and the script must
# exist in this stage; copying them AFTER the dependency layer keeps `clojure -P` cached
COPY src /app/src
COPY scripts/kb_embed_provision.clj /app/scripts/kb_embed_provision.clj

ARG WITH_EMBEDDING=0
# the directory EXISTS either way (empty when not baking the model), so the runtime COPY below has
# a source in BOTH modes. `cp -r <cache>/.` copies the CONTENTS of the cache: with <dest> already
# present, a bare `cp -r <cache> <dest>` would NEST them as <dest>/kb-embed-models/<model>.
RUN mkdir -p /opt/kb-embed-models && \
    if [ "$WITH_EMBEDDING" = "1" ]; then \
      clojure -M -e "(load-file \"scripts/kb_embed_provision.clj\") ((resolve (quote kb-embed-provision/-main)))" && \
      cp -r "$HOME/.cache/kb-embed-models/." /opt/kb-embed-models/ ; \
    fi

FROM docker.io/library/eclipse-temurin:21-jre@sha256:227118764cccd3c3294617061aaa93a08309c63a395eefa83e6b35032992ea99 AS runtime
LABEL org.opencontainers.image.title="KnowledgeBase" \
      org.opencontainers.image.description="A pure-Clojure Xanadu-like framework, served over MCP" \
      org.opencontainers.image.source="https://github.com/" \
      org.opencontainers.image.licenses="MIT"

# the jars the resolved classpath points at, at the SAME absolute paths (/app/.m2, readable by
# uid 1000; the deps stage's /root/.m2 is mode 700 and would make every java start fail)
COPY --from=deps /app/.m2 /app/.m2
COPY --from=deps /app/classpath.txt /app/classpath.txt

# the project itself: the server needs src/, and scripts/ travels with it so the container can also
# run the loop's drivers (build a cosmos, curate it, ingest a corpus)
COPY --from=deps /app/src /app/src
COPY scripts /app/scripts
COPY docs /app/docs
COPY deps.edn build.clj README.md /app/
WORKDIR /app

# the model directory, empty or baked — present in both modes
COPY --from=deps /opt/kb-embed-models /opt/kb-embed-models

# THE VECTOR TIER lives on the VOLUME, not in the container's home: a format-3 sidecar carries
# index metadata only, so an ephemeral tier would come back empty after every restart (a flagged
# refill, never corruption). /data is the writable, volume-backed directory in both the bare
# `podman run` case (1777) and the manifest (fsGroup + mount).
ENV KB_COSMOS=/data/cosmos.edn \
    KB_HTTP_HOST=0.0.0.0 \
    KB_HTTP_PORT=8080 \
    KB_EMBED_MODEL_CACHE=/opt/kb-embed-models \
    KB_VECTOR_STORE=/data/vectors

VOLUME ["/data"]
EXPOSE 8080

# A non-root user, so `runAsNonRoot: true` in the manifest is backed by the image rather than
# asserted about it. The JRE base image ALREADY ships uid 1000 (`ubuntu`), which is the UID
# deploy/k8s.yaml pins — `useradd --uid 1000` is a hard failure (`UID 1000 is not unique`) and the
# previous image never reached this line because the missing model directory aborted the build
# first, so there is nothing to create.
#
# ACCESS IS EXPRESSED AS MODES, NOT OWNERSHIP, on purpose: a ROOTLESS build cannot chown to a uid
# outside its user-namespace mapping (`chown: Invalid argument`), and the runtime needs the ACCESS
# (read /app and the model dir, write /data), not the ownership. /app is world-readable; /data is
# world-writable with the sticky bit so the server can create a cosmos when NO volume is mounted,
# while a mounted volume or the manifest's fsGroup supplies its own permissions. /home/ubuntu is
# made traversable because the base leaves it mode 750 root:root.
RUN mkdir -p /data \
 && chmod -R a+rX /app /opt/kb-embed-models /home/ubuntu \
 && chmod 1777 /data
USER 1000

# NO image-level HEALTHCHECK on purpose: the base JRE image's /bin/sh is dash, where the usual
# `/dev/tcp` trick does not exist, so such a check would always fail. The container's health is
# checked where it is actually used — the Deployment's TCP probes on 8080 (deploy/k8s.yaml), or
# `podman run --health-cmd` if you want one here.

# THE ENTRYPOINT FORWARDS ITS ARGUMENTS, so the image can run ANY main rather than only the one
# it hardcodes. A shell-string entrypoint that named the namespace itself SWALLOWED every appended
# command — measured: `podman run <image> sh -c 'echo hi'` started the HTTP server instead — so the
# stdio invocation documented here could not work at all, and the failure surfaced as a bind
# refusal (0.0.0.0 with no token) that named nothing about the real mistake. `"$@"` receives
# whatever follows the image name (`--` becomes $0, which `sh -c` ignores); CMD supplies the
# default when nothing is appended. `command:`/`args:` in deploy/k8s.yaml still REPLACE both,
# which is how the initContainer runs a driver.
#
#   default (remote clients):  podman run -p 8080:8080 -e KB_AUTH_TOKEN=… knowledgebase
#   stdio (a local MCP host):  podman run -i --rm knowledgebase -m knowledgebase.mcp
#   any other main:            podman run --rm knowledgebase -m knowledgebase.transport.http
ENTRYPOINT ["sh","-c","exec java -cp \"$(cat /app/classpath.txt)\" clojure.main \"$@\"","--"]
CMD ["-m","knowledgebase.transport.http"]
