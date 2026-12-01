# Requirements

This project requires substantial resources to run properly. Make sure your system meets these requirements before proceeding.

## System Requirements

| Resource | Minimum | Recommended |
|----------|---------|-------------|
| RAM | 2.5 GB | 4 GB |
| CPU Cores | 6 | 8+ |
| Storage | 15 GB | 25+ GB |
| Java | 25 | 25 |

The RAM figures are for the installer's default selection: the prototype lobby, a hub and an island, plus the five default services.

### RAM Distribution

RAM scales with how much you choose to run. The installer estimates it before installing and shows the result on its summary screen:

- **Base** (MongoDB, Redis, the proxy, PicoLimbo and the pack server): 900 MB minimum, 1.5 GB recommended
- **Each game server**: 300 MB minimum, 450 MB recommended
- **Each service**: 140 MB minimum, 220 MB recommended

Running everything — all 28 server types and all 13 services — comes to roughly 10.9 GB minimum and 16.6 GB recommended.

## Software Requirements

### Docker Deployment

The host needs Docker Engine/Desktop with Compose and Buildx, Git and curl. Images supply Java 25, MongoDB and Redis. The [dependency guide](/docs/docker/setup#install-host-dependencies-yourself) covers distribution-specific setup, macOS and Windows/WSL2. Installer binaries target Linux/macOS AMD64 and ARM64; Windows users can run the Linux installer in WSL2.

Use Linux containers with images native to the daemon architecture. MongoDB has additional [CPU/kernel requirements](https://www.mongodb.com/docs/manual/administration/production-notes/); check the Docker VM/remote host, not only the client OS. Desktop/WSL memory allocation may be smaller than physical RAM.

The estimates above describe the default installer workload, not the larger checked-in Compose selection or every player/world load. [Runtime Limits](/docs/docker/setup#runtime-limits) explains per-container caps; leave capacity for other JVMs, native memory, databases and the OS.

### Manual Deployment Without Docker

| Software | Purpose | Download |
|----------|---------|----------|
| Java 25 | Proxy/game/service runtime | [Eclipse Adoptium](https://adoptium.net/) |
| MongoDB | Database | [MongoDB Community](https://www.mongodb.com/try/download/community) |
| Redis | Data storage, caching and messaging | [Redis](https://redis.io/download/) |
| MongoDB Compass (optional) | Database inspection | [MongoDB Compass](https://www.mongodb.com/products/compass) |

Verify `java -version` uses Java 25 in the shell/service account that starts the JARs. Follow the [manual proxy guide](/docs/setup/proxy) for remaining configuration.

## Network Requirements

Players normally need host access to `25565` (proxy) and `7270` (resource packs). API port `8080` is published when configured. Game-server ports (`20000+`) and PicoLimbo (`65535`) stay internal to Docker unless explicitly published.

The installer keeps MongoDB (`27017`) and Redis (`6379`) internal by default; `--expose-ports` publishes them. The checked-in manual Compose file publishes both database ports. Do not expose unauthenticated databases publicly. Check published ports for conflicts and allow player traffic through the appropriate firewall.
