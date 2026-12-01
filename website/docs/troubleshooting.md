# Troubleshooting

Common issues and their solutions.

## Connection Issues

### Redis Connection Failed

**Error**:
`redis.clients.jedis.exceptions.JedisConnectionException: Failed to connect to any host resolved for DNS name.`

**Solutions**:

1. Verify Redis/Memurai is running
2. Check the `redis-uri` in `config.yml`
3. On Windows, try [this Redis port](https://github.com/tporadowski/redis/releases) instead of Memurai

### Can't Connect to Server

**Symptoms**: Client times out or refuses connection

**Checklist**:

1. Is Velocity proxy running?
2. Is at least one game server running?
3. Is PicoLimbo running?
4. Check if the `velocity-secret` matches everywhere:
    - `forwarding.secret` (Velocity)
    - `config.yml` (game servers)
    - `server.toml` (PicoLimbo)

### MongoDB Connection Failed

**Solutions**:

1. Verify MongoDB is running on port 27017
2. Check `mongodb` in `config.yml`
3. If using authentication, include credentials in URI:
   ```
   mongodb://username:password@localhost:27017
   ```

## Gameplay Issues

### "You have strayed too far from spawn!"

**Cause**: The static region catalog is missing or invalid

**Solution**:

1. Ensure `configuration/skyblock/Minestom.regions.yml` exists
2. Restart the game server

### Data saving issues between changing servers

**Cause**: Running a Velocity build other than the one the project targets

**Solution**:

1. Download the Velocity 4.3.1 build linked in [Proxy Setup](/docs/setup/proxy), the same stock PaperMC build the Docker image uses
2. Replace your Velocity proxy with that version
3. Restart the proxy (which will also restart all game servers)

### Resource Pack Fails to Load

The client downloads the pack from the pack server on port `7270`. When `resource-packs.<pack>.server-url` in `config.yml` points at `127.0.0.1` or `localhost`, each player gets the address they typed to join, with port `7270`. Port `7270` has to be reachable from the player's machine (open it in the firewall next to `25565`).

When players join through a domain or tunnel that only forwards `25565`, set `server-url` to a URL that reaches the pack server, for example:

```yaml
resource-packs:
    skyblockpack:
        server-url: https://packs.example.com
    ravengard:
        server-url: https://packs.example.com
```

The game server log prints `Sending resource pack <hash> to <player> from <url>` for each player, and the status the client reported when the pack fails:

- `FAILED_DOWNLOAD`: the client could not reach the URL in the log line.
- `FAILED_RELOAD`: the client downloaded the pack but could not apply it. World assets older than version 2 ship shaders that 26.3 clients cannot compile. Run the installer again (or choose **Install** for an existing installation) to replace them; `configuration/world-assets.version` holds the installed version. For a manual setup, download the [world files](/docs/setup/game-servers) again and replace `configuration/resourcepacks/skyblockpack` and `configuration/resourcepacks/ravengard`.

A player whose pack fails is sent back to a lobby.

### Players Can't See Each Other

**Cause**: Multiple servers not syncing through Redis

**Solution**:

1. Verify Redis is running
2. Check all servers use the same `redis-uri`
3. Restart all game servers

### Auctions Not Working

**Cause**: Auction service not running

**Solution**:

1. Start `ServiceAuctionHouse.jar`
2. Verify MongoDB connection
3. Check for errors in service logs

### Party System Not Working

**Cause**: Party service not running

**Solution**:

1. Start `ServiceParty.jar`
2. Verify Redis connection
3. Check service logs for errors

## World Issues

### No Prototype Lobby Available

If joining says there are no Prototype Lobby servers available, the `prototype_lobby` container is crash-looping because `configuration/world/hypixel_prototype_lobby.polar` is missing. Check `docker logs prototype_lobby`, download the [world files](/docs/setup/game-servers), extract them into `configuration/` and run `docker compose up --build -d` again.

### World Not Loading

**Checklist**:

1. World folder exists in correct location
2. World folder name matches expected name exactly
3. World contains valid region files

### Missing Hub Features

**Cause**: Required world data or static catalogs are missing

**Solution**:

- Ensure `configuration/skyblock/Minestom.fairysouls.yml` exists
- Ensure `configuration/skyblock/Minestom.regions.yml` exists
- Ensure `configuration/skyblock/Minestom.crystals.yml` exists

## Docker Issues

### Collect Evidence First

Choose **Diagnose startup** from the installer home menu/dashboard, or save a private report:

```bash
skyblock-installer --doctor --dir "$HOME/.hypixel-skyblock" --report startup-report.txt
```

For a checkout, use `--dir "$PWD"`. If the binary is not on PATH, use the bootstrap in [Docker Setup](/docs/docker/setup#diagnose-startup-and-export-a-support-report). Doctor does not start/pull/build anything in Docker or alter volumes. Exit `1` can mean the report contains findings; check whether the file was saved before treating it as a collection failure.

### Symptom, Evidence and Recovery

| Symptom | Evidence | Interpretation and recovery |
|---------|----------|-----------------------------|
| Cannot reach daemon | `docker version`, `docker context show`, `docker info` | Start the intended Engine/Desktop daemon and check the context. Use the appropriate rootless/Desktop/native Linux socket instructions; do not install a second daemon as a generic fix. |
| `no matching manifest` / `exec format error` | Doctor's daemon platform and Compose overrides | Use a native Linux image for the daemon. The client distribution is not a reason to force AMD64 on ARM64. Rebuild local application images after changing platforms. |
| Database unhealthy | `docker compose ps -a`; `docker compose logs --tail 80 mongodb redis` | Read the first database error and latest health-check result before starting Java services. Preserve volumes. |
| Exit `137` | `OOMKilled`, container limit, host/VM memory | SIGKILL alone does not prove OOM. When established, run fewer services or raise the relevant budget with native-memory headroom. |
| `UnsupportedClassVersionError` | Java metadata and current-run log | Rebuild the pinned Java 25 image; check the actual runtime for manual deployment. Host Java does not change Java inside an image. |
| VM initialization / unsupported JVM option | `JDK_JAVA_OPTIONS`, `JAVA_TOOL_OPTIONS`, log | Remove unsupported flags or correct the runtime. Redact options before sharing. |
| Missing/corrupt JAR | `SERVICE_CMD`, image build log | Restore the local JAR or retry the failed download and rebuild. Restarting cannot repair an image artifact. |
| Connection refused / DNS failure | Config, database health, doctor's proxy-network check | Docker applications normally use the `mongodb` / `redis` service names. `localhost` is the current container. Check networks, URIs and authentication. |
| Proxy listens but servers do not register | Proxy `ProxyInitializeEvent` errors and game logs | Resolve plugin/config/database failures first; a listening port alone does not establish plugin readiness. |
| Missing world/pack files | Game/pack log and asset checks | Host and image/runtime files can differ. Import current assets, rebuild the game image and retry checked startup. |

To inspect the daemon platform directly:

```bash
docker info --format '{{.OSType}}/{{.Architecture}}'
```

Compose commands use service names (`proxy`, `mongodb`, `redis`, `hypixelcore_hub`), rather than container names such as `hypixel_proxy`.

### MongoDB Container Exits or Is Unhealthy

The installer stops with a database startup failure, followed by the container's exit code and its last log lines. Read the same details by hand with:

```bash
docker logs --tail 50 hypixel_mongo
docker inspect hypixel_mongo --format '{{.State.ExitCode}} {{.State.OOMKilled}}'
```

- `OOMKilled` is `true`: Docker ran out of memory. Exit `137` alone only establishes SIGKILL; check Docker/host logs for the cause. Raise the memory limit in Docker Desktop (Settings > Resources) or `memory=` in `.wslconfig` on WSL, or select fewer servers.
- `132`: illegal instruction. Check the Docker CPU: AVX is required on amd64, ARMv8.2-A or later on arm64; VM CPU features must be exposed to the guest.
- `139`: segmentation fault. Check MongoDB logs and the Docker daemon kernel against the [MongoDB production notes](https://www.mongodb.com/docs/manual/administration/production-notes/). The host client kernel may differ from Docker Desktop's Linux VM kernel.
- `62`: incompatible data files. Preserve and back up the volume, read the log for the required MongoDB version/feature compatibility version, and follow the supported upgrade path. Do not delete or downgrade the database as a troubleshooting shortcut.

For any other exit code, post the log output in #code-help.

### Can't Connect to Docker Server

**Checklist**:

1. Proxy container is healthy
2. At least one game server container is running
3. Connect to `localhost:25565`

### Containers Keep Restarting or Have Stopped After Failure

Installer startup disables automatic restarts temporarily. Failed/hung containers stay stopped with logs intact; fix the cause and use **Start all** again. Runtime defaults to `on-failure:3`, which bounds crash retries and does not automatically start containers after a daemon reboot. Choose `RESTART_POLICY=unless-stopped` explicitly after verifying stability if you need reboot startup.

Inspect `docker compose logs --tail 80 <service-name>` and the report before rebuilding/restarting. Slow databases need readiness checks; wrong Java flags, missing files and incompatible data need their causes fixed. Repeated restarts and volume deletion are not repairs.

## Performance Issues

### High Memory Usage

Inspect `docker stats --no-stream` and per-role limits in `.env`. Java defaults to a 64 MiB initial heap and a maximum of 70% of the container limit. Raise `GAME_MEMORY_LIMIT`, `SERVICE_MEMORY_LIMIT`, or another relevant cap only after checking Docker/VM capacity and native-memory headroom. An `-Xmx` equal to the container limit can still lead to an OOM kill.

Run fewer services/servers when memory is tight. Do not allocate a large fixed `-Xms` to every JVM on a small host. See [Runtime Limits](/docs/docker/setup#runtime-limits).

### Lag Spikes

**Common causes**:

1. Insufficient RAM
2. MongoDB on slow storage (use SSD)
3. Too many players per server instance

## Getting Help

If you're still having issues:

1. **Check logs** for specific error messages
2. **Search existing issues** on [GitHub](https://github.com/Swofty-Developments/HypixelRecreation/issues)
3. **Join Discord** at [discord.swofty.net](https://discord.swofty.net)
4. **Ask in #code-help** with the reviewed doctor report, failing service, startup action and steps tried. Redaction does not remove every player detail, hostname or custom sensitive log format. Do not post `.env`, full database URIs, raw `docker inspect`, or unreviewed configuration/log archives.

:::alert warning
Pinging staff members won't solve your issue faster!
:::
