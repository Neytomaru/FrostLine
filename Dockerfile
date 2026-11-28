FROM gradle:9.6.0-jdk21 AS plugin-build
WORKDIR /workspace
COPY . .
RUN gradle --no-daemon clean build

FROM itzg/minecraft-server:java21

# Java server for Minecraft 1.21.11 with Paper plugin support.
# On Railway, mount a persistent volume at /data and expose TCP port 25565.
COPY --from=plugin-build /workspace/FrostlineGuard/build/libs/FrostlineGuard-0.1.0.jar /opt/frostline/plugins/
COPY --from=plugin-build /workspace/FrostlineCore/build/libs/FrostlineCore-0.1.0.jar /opt/frostline/plugins/
COPY entrypoint.sh /opt/frostline/entrypoint.sh

ENV TYPE=PAPER \
    VERSION=1.21.11 \
    MAX_MEMORY=3G \
    ONLINE_MODE=TRUE \
    OPS=flytomaru \
    EXISTING_OPS_FILE=SYNCHRONIZE \
    ENABLE_ROLLING_LOGS=true \
    MODRINTH_PROJECTS="grimac,essentialsx,luckperms,coreprotect,griefprevention"

EXPOSE 25565

ENTRYPOINT ["/bin/sh", "/opt/frostline/entrypoint.sh"]

# EULA is intentionally not accepted in this file. Set EULA=TRUE in Railway
# only after the server owner has read and accepted Minecraft's EULA.
