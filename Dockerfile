FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates \
        curl \
        libasound2 \
        libatk-bridge2.0-0 \
        libatk1.0-0 \
        libcairo2 \
        libcups2 \
        libdbus-1-3 \
        libdrm2 \
        libegl1 \
        libgbm1 \
        libgl1-mesa-dri \
        libgles2 \
        libgtk-3-0 \
        libnss3 \
        libwayland-client0 \
        libwayland-cursor0 \
        libwayland-egl1 \
        libx11-6 \
        libxcomposite1 \
        libxdamage1 \
        libxext6 \
        libxfixes3 \
        libxkbcommon0 \
        libxrandr2 \
        libxtst6 \
        weston \
        xauth \
        xvfb \
    && rm -rf /var/lib/apt/lists/*

# Minecraft 26.x renders through renderpearl on SDL3 and cannot start on Xvfb
# (no Vulkan device, no matching GLX visual). weston's headless backend plus
# Mesa llvmpipe is the windowless display for those lanes; xvfb stays for older
# ones. The daemon picks between them per lane, and this image ships both.
ENV CRAFTLESS_WESTON_WRAPPER=/usr/local/bin/craftless-weston-windowless

ENV CRAFTLESS_WORKSPACE=/var/lib/craftless
ENV CRAFTLESS_PORT=8080
# No CRAFTLESS_FABRIC_DRIVER_MOD here: the image ships every packaged driver lane
# and /opt/craftless/driver-mods.json selects the lane per Minecraft version.
# Setting the single-jar variable pins every client to one lane and suppresses
# manifest discovery, so operators may still set it explicitly to force a lane.

COPY build/docker/craftless/ /opt/craftless/
COPY docker/entrypoint.sh /usr/local/bin/craftless-entrypoint
COPY docker/craftless-weston-windowless /usr/local/bin/craftless-weston-windowless

RUN chmod +x /usr/local/bin/craftless-entrypoint /usr/local/bin/craftless-weston-windowless \
    && mkdir -p /var/lib/craftless

VOLUME ["/var/lib/craftless"]
EXPOSE 8080

ENTRYPOINT ["craftless-entrypoint"]
