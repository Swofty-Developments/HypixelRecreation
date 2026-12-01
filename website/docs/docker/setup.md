# Docker Setup

## Quick Install (Linux / macOS)

The fastest way to get running. A single command downloads the native installer and launches an interactive TUI that handles everything:

```bash
curl -fsSL skyblock-installer.swofty.net | bash
```

This fetches the prebuilt `skyblock-installer` binary for your platform from the [latest release](https://github.com/Swofty-Developments/HypixelRecreation/releases/latest), caches it under `~/.cache/skyblock-installer`, and runs it. The installer will:

1. Check its dependencies (`docker`, `docker compose` v2, Buildx, a reachable daemon, `git`, `curl`) and offer to install anything missing
2. Let you pick which server types and services to run
3. Show a summary of your choices with an estimated RAM figure for that selection
4. Generate all configuration and Docker Compose files
5. Build and start everything in the correct order
6. Drop you into a management dashboard

The installer itself is a self-contained Go binary with no runtime dependencies of its own.

### Dependencies

You do not need Docker installed beforehand. If anything is missing, the installer shows a **Missing dependencies** screen listing what is absent and the exact official commands for your distribution, and offers to run them for you:

- `i` runs the commands (they use `sudo`, so you will be prompted for your password)
- `r` re-checks once you have finished
- `Esc` goes back if you would rather run them yourself

You can reach the same screen any time from **Check dependencies** on the home menu.

The installer offers commands for recognized distributions. Ubuntu derivatives must supply their upstream `UBUNTU_CODENAME`; unknown derivatives receive manual guidance rather than a guessed Docker repository. Review the commands before running them, or install dependencies yourself.

### Install Host Dependencies Yourself

For Docker deployment, the host needs Docker Engine/Desktop, Compose, Buildx, Git and curl. Java, MongoDB and Redis run in containers. Go is only needed to build the installer from source.

| Host | Bootstrap tools | Docker installation |
|------|-----------------|---------------------|
| Debian / Ubuntu | `sudo apt-get update`, then `sudo apt-get install -y curl git` | Use the official [Debian](https://docs.docker.com/engine/install/debian/) or [Ubuntu](https://docs.docker.com/engine/install/ubuntu/) repository instructions, including Compose and Buildx. |
| Fedora / RHEL | `sudo dnf install -y curl git` | Use the matching [Fedora](https://docs.docker.com/engine/install/fedora/) or [RHEL](https://docs.docker.com/engine/install/rhel/) repository. DNF5 repository syntax differs from DNF4. |
| Arch | `sudo pacman -Syu curl git` | Install the distribution's Docker, Compose and Buildx packages. |
| openSUSE | `sudo zypper install curl git` | Install the distribution's Docker, Compose and Buildx packages. |
| macOS | Install Git with the Apple command line tools (`xcode-select --install`) or Homebrew. | Install and launch [Docker Desktop](https://docs.docker.com/desktop/setup/install/mac-install/); Compose and Buildx are included. |
| Windows / WSL2 | Run Git/curl and the Linux installer inside your WSL distribution. | Enable [Docker Desktop's WSL2 backend](https://docs.docker.com/desktop/features/wsl/), Linux containers and integration for your distribution. Avoid a second independent Engine inside that distribution when using Desktop integration. |

For native Linux Engine installations, start the daemon with your distribution's service manager and follow Docker's [post-installation instructions](https://docs.docker.com/engine/install/linux-postinstall/) for socket access. Rootless Docker and Desktop use different daemon arrangements; a socket error does not always require adding a group.

Verify the client and daemon before installation:

```bash
docker version
docker compose version
docker buildx version
docker info
```

The server section of `docker version` and `docker info` must succeed. Image selection follows the daemon platform, not the client Linux distribution. Check the Docker VM/remote host's architecture, CPU features and kernel against [MongoDB's requirements](https://www.mongodb.com/docs/manual/administration/production-notes/). An ARM64 image being available does not establish CPU compatibility.

:::alert warning
Installing Docker adds your user to the `docker` group, and Linux only applies group membership at login. The installer will tell you to close your shell, open a new one, and run it again — this is expected and not a failure.
:::

### What You'll See

The installer walks you through:

| Step              | What It Does                                                              |
|-------------------|---------------------------------------------------------------------------|
| Dependencies      | Checks for Docker, Compose v2, Buildx, a reachable daemon, git and curl, and offers to install what is missing |
| Configuration     | Pick install directory, bind IP, online mode                              |
| Server Selection  | Choose from 14 SkyBlock servers and 13 lobby/minigame servers             |
| Service Selection | Pick which microservices to run (Party is required)        |
| Summary           | Recaps your choices and estimates the RAM the selection needs             |
| Build & Launch    | Builds Docker images, starts containers in order, waits for health checks |

The Summary figure estimates the selected workload. Before building or starting, the installer also checks the Docker daemon's platform, RAM and kernel, image-platform support, and conflicting architecture overrides. On a local Linux daemon it checks available disk space, published ports and x86 AVX support. For Docker Desktop or remote daemons, checks that cannot be established from the client are reported explicitly; verify the VM/remote host's disk space, ports and CPU features separately.

Startup is sequential: MongoDB, Redis, the proxy/plugin, Limbo, the pack server, services, then game servers. Each service must pass readiness and a short stability check within five minutes. During this process automatic restarts are disabled. If startup fails, inspect the printed error and container logs, fix the cause, and select **Start all** again. Restart policies are restored only once every selected service passes.

### Management Dashboard

To manage an existing install, run the installer again — it detects your installation and offers to open the dashboard:

```bash
curl -fsSL skyblock-installer.swofty.net | bash
```

By default it installs to `~/.hypixel-skyblock`; pass `-dir <path>` to use a different location (`curl -fsSL skyblock-installer.swofty.net | bash -s -- -dir /opt/skyblock`). From the home menu choose **Manage existing installation** to reach the dashboard, which provides:

- **Refresh status** - Live view of every container's health
- **Diagnose startup** - Display the read-only diagnostic report; also available on the home menu before installation
- **Start all / Stop all** - Control all containers at once
- **Restart container** - Restart an individual container
- **Rebuild and update** - Pull the latest JARs and rebuild images
- **Configure servers/services** - Change which servers and services run
- **Make player STAFF** - Promote a player to staff rank via the database
- **View logs** - Tail logs from any container
- **Fresh reinstall / Uninstall** - Recreate or remove the deployment

## Manual Setup

If you prefer to set things up manually or aren't on Linux, you can use Docker Compose directly.

### Prerequisites

- [Docker](https://docs.docker.com/engine/install/) with Docker Compose v2
- Git

### 1. Clone the Repository

```bash
git clone https://github.com/Swofty-Developments/HypixelRecreation.git
cd HypixelRecreation
```

### 2. Configure

The application containers use `configuration/config.docker.yml`, unless a host `configuration/config.yml` overrides it. Docker database URIs normally use service names: `mongodb://mongodb` and `redis://redis:6379`. `localhost` inside an application refers to that container.

Add a unique forwarding secret to the repository's `.env` file, preserving existing settings:

```dotenv
FORWARDING_SECRET=replace-with-a-long-random-secret
```

All services inherit it from the Compose anchor. Keep the file private. Configure the resource-pack URL for players on other machines as described below.

### 3. Build and Start in Stages

The game image downloads world files (`world/`, `resourcepacks/`, `limbo.schem`) when absent from the build context. To use a mirror, pass `--build-arg WORLD_ASSETS_URL=<zip-url>` when building `pack_server`.

Build the runtime images and start only the databases first:

```bash
docker compose config --quiet
docker compose build proxy pack_server
docker compose up -d --wait --wait-timeout 180 mongodb redis
docker compose ps -a
```

Resolve unhealthy database logs before starting Java services. Then start the proxy:

```bash
docker compose up -d --wait --wait-timeout 180 proxy
docker compose logs --tail 80 proxy
```

The proxy health check establishes that the port listens. Check that the SkyBlock plugin loaded without a `ProxyInitializeEvent` failure. The installer checks these logs automatically; manual Compose does not apply its full readiness sequence.

Start the entry lobby and supporting processes individually:

```bash
docker compose up -d pico_limbo
docker compose up -d pack_server
docker compose up -d service_party
docker compose up -d prototype_lobby
docker compose logs --tail 80 prototype_lobby
```

The game should log `Received server name:`. This first boot checks the entry lobby. Add the hub, island and services required for your chosen game one at a time, watching memory and logs:

```bash
docker compose up -d hypixelcore_hub
docker stats --no-stream
```

A bare `docker compose up -d` starts every selected service. The checked-in file selects more servers than a minimal installer selection; check your memory budget first.

### 4. Stop Containers

```bash
docker compose down
```

## Runtime Limits

The shared game image is built by the application services; there is no builder container to keep running. The installer builds it once using `docker compose build proxy pack_server`.

Both deployment paths use these overridable container limits. Set values in the installation's `.env` file before building/starting:

```dotenv
GAME_MEMORY_LIMIT=1536m
SERVICE_MEMORY_LIMIT=512m
PROXY_MEMORY_LIMIT=512m
PACK_MEMORY_LIMIT=768m
MONGO_MEMORY_LIMIT=1g
REDIS_MEMORY_LIMIT=256m
LIMBO_MEMORY_LIMIT=128m
```

These are per-container limits, not preallocated memory or measured minimum requirements. Java starts with a 64 MiB heap and caps its heap at 70% of the container limit, leaving headroom for native memory. To change Java options, set `JDK_JAVA_OPTIONS`; preserve appropriate native-memory headroom when doing so.

The default restart policy is `on-failure:3` to bound repeated crashes. It does not automatically restart containers after the Docker daemon reboots. After verifying a stable deployment, set `RESTART_POLICY=unless-stopped` if you want that behavior. Apply changes with `docker compose up -d`, or **Start all** through the installer for checked startup.

MongoDB remains on the 8.0.9 data version. The installer rejects daemon kernels known to be unsafe for that version rather than changing database versions or deleting data. Manual Compose users must also check [MongoDB's production notes](https://www.mongodb.com/docs/manual/administration/production-notes/) for CPU/kernel compatibility before starting. Back up existing databases before any deliberate version change.

## What Gets Started

The Docker Compose setup starts:

| Container            | Purpose                                     |
|----------------------|---------------------------------------------|
| MongoDB              | Database                                    |
| Redis                | Caching & messaging                         |
| Velocity Proxy       | Player connections                          |
| PicoLimbo            | Connection queue                            |
| Resource Pack Server | Serves the resource packs on port 7270      |
| Game Servers         | Gameplay instances                          |
| Services             | Microservices (API, Auctions, Bazaar, etc.) |

## Connecting

Once everything is running, connect with your Minecraft client to:

```
localhost:25565
```

Set **Server Resource Packs** to *Enabled* on the server entry, or the HUD, minimap and custom models will not load.

The pack URL is handed to your client rather than resolved inside the container, so it stays a host address. If players connect from another machine, set `resource-packs` in `configuration/config.docker.yml` to your LAN or public IP and make sure port `7270` is reachable:

```yml
resource-packs:
    skyblockpack:
        server-url: http://192.0.2.10:7270
    ravengard:
        server-url: http://192.0.2.10:7270
```

## Diagnose Startup and Export a Support Report

Run doctor against the directory containing your Compose file:

```bash
curl -fsSL skyblock-installer.swofty.net | bash -s -- \
  --doctor --dir "$HOME/.hypixel-skyblock"
```

For a manual checkout, use `--dir "$PWD"`. The bootstrap may download the installer binary itself. Doctor does not install dependencies, pull/build images, create/start/restart containers or change configuration/volumes. It works on stopped deployments and reports host dependencies before installation. Collection is bounded to three minutes.

If the binary is on your PATH, export a private report with:

```bash
skyblock-installer --doctor --dir "$HOME/.hypixel-skyblock" \
  --report startup-report.txt
```

`--report` requires `--doctor`, creates a new owner-only read/write file and refuses existing files or symlinks. A report is still written when problems are found. Exit `0` means no failing checks, `1` means findings/collection or file errors, and `2` means invalid usage. Warnings and skipped checks can remain with exit `0`; this does not establish gameplay readiness.

The report includes dependency/daemon details, host configuration keys, assets, cached image platforms, container state/health/restarts/OOM and a bounded current-run log tail. It pings MongoDB/Redis only when already running and checks reachability from the running proxy. Custom database authentication may require an authenticated manual check. Java release metadata is read without launching another JVM; stopped containers stay stopped.

Known configuration/environment secrets, URI credentials, common credential assignments/auth headers and private-key blocks are redacted before output. This is not full anonymization: review player data, hostnames, custom log formats and unrecognized credentials before sharing. Share the reviewed report rather than `.env`, full configuration, raw `docker inspect` or an unreviewed log archive.

Direct inspection uses Compose **service names**:

```bash
docker compose ps -a
docker compose logs --tail 80 mongodb redis
docker compose logs --tail 80 proxy
docker compose logs --tail 80 hypixelcore_hub
```

See [Troubleshooting](/docs/troubleshooting#docker-issues) for interpretation and recovery steps.

## Data Persistence

MongoDB uses the `mongo-data` named volume. Redis uses `redis-data` with AOF enabled in both deployment paths. These volumes survive container recreation and `docker compose down`; `down --volumes` deletes them.

The host `configuration/` directory is mounted at `/app/configuration_files`. Java entrypoints copy it into each container's `/app/configuration`, which also contains image-baked assets. Data written only to a container's internal filesystem is not automatically persisted by that host mount. Back up database volumes and any mutable world data before recreation/migration; do not assume every world save is in a named volume.
