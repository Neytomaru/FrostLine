# Railway Minecraft server (Paper 1.21.11)

This is a deployable server configuration prepared for Railway. It uses Paper,
because Paper supports the server plugins requested here. It does not run
Fabric mods on the server. Client-only visual mods can remain installed on each
player's client.

## Included plugins

- **FrostlineGuard** — our own Paper checks for server-rejected movement,
  sustained high movement, hovering, hit reach, swing rate, and blocked hits.
  A hit without line of sight is cancelled and permanently bans the attacker
  by default. Other checks log violations to
  `plugins/FrostlineGuard/logs/violations.log` and alert staff; they do not
  automatically ban. A single-observation auto-ban can have false positives;
  set `checks.wall-hit.permanent-ban: false` to disable it.
- **FrostlineCore** — our own rules, warning, ban, and unban plugin. Commands:
  `/frules [chat]`, `/fwarn`, `/fwarnings`, `/fban`, and `/funban`.
- **GrimAC** — server-side movement/cheat detection.
- **EssentialsX** — common commands, including moderation commands such as
  kick/ban/tempban/mute.
- **LuckPerms** — roles and fine-grained permission management.
- **CoreProtect** — block/inventory activity history and rollback tools.
- **GriefPrevention** — player claims and basic grief protection.

The container builds FrostlineGuard and FrostlineCore from source, installs or
updates their jars in the persistent plugins directory at startup, and
downloads the other plugins from Modrinth. Modrinth selects versions compatible
with Paper and Minecraft 1.21.11.

## Railway setup

1. Create a dedicated GitHub repository whose root contains the contents of
   this directory (`Dockerfile`, `settings.gradle`, `FrostlineGuard/`,
   `FrostlineCore/`, and the remaining files here). Deploy that repository as
   a Docker service; its root must be the Docker build context.
2. Add a Railway volume mounted at `/data`; this is where the world, plugin
   jars, and configs persist.
3. Add a TCP Proxy for internal port `25565`. Players connect to the proxy
   hostname and port Railway assigns.
4. Review Minecraft's EULA yourself. If you agree, set Railway variable
   `EULA=TRUE`; the server intentionally does not accept it on your behalf.
5. Set the Railway memory limit high enough for the configured `MAX_MEMORY`
   (3 GB). Adjust `MAX_MEMORY` downward if the service limit is lower.

`OPS=flytomaru` grants the named account Minecraft operator privileges, which
include broad server control. It is configured because you explicitly asked
for that account to have rights. Keep the server in online mode so account
ownership is checked by Minecraft authentication.

## Default rules to publish with `/rules`

1. No cheats, hacked clients, or exploiting bugs.
2. No harassment, hate speech, threats, or spam.
3. Do not grief or steal outside claims; respect other players' builds.
4. Do not share private information or impersonate other players/staff.
5. Staff decisions can be appealed politely; do not evade a ban with another
   account.

The starter text is in `Essentials-rules.txt`. After the first successful
start, copy it to `/data/plugins/Essentials/rules.txt` using Railway's volume
file manager. EssentialsX serves it through `/rules`; the `#chat` section is
available with `/rules chat`.

## Admin commands

- `/frules [chat]`, `/fwarn`, `/fwarnings`, `/fban [duration]`, `/funban`
- `/ban <player> [reason]`, `/tempban <player> <duration> [reason]`,
  `/kick <player> [reason]`, `/mute <player> [duration] [reason]`
- `/lp editor` opens LuckPerms' permission editor.
- `/co inspect`, `/co lookup ...`, `/co rollback ...` inspect and undo logged
  changes. Review the lookup preview before applying a rollback.
- `/claimslist` lists a player's protection claims.

## Deployment status

The Railway project **Frostline Minecraft Server** exists, but no service has
been deployed and there is no server IP yet. A dedicated GitHub repository is
still needed. The connected GitHub integration in this session cannot create a
repository, so create an empty repository first and then connect it to Railway.
The account owner must review and accept the EULA before the server can start.

The custom plugins build with Gradle 9.6.0 and Java 21. Their source and jars
are included in the portable package, but they have not yet been loaded into a
live Paper server.
