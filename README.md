# Hypixel

![Gameplay](.github/media/demo.gif)

[<img src="https://discordapp.com/assets/e4923594e694a21542a489471ecffa50.svg" alt="Discord" height="55" />](https://discord.swofty.net)

A 26.2 Minestom-based recreation of Hypixel with a properly abstracted, scalable microservices architecture. A setup guide can be found **[here](https://www.youtube.com/watch?v=XgIzgHGRB3s)**.

> **Note**: This implementation is under active development and is not yet production-ready.

## Documentation

Full documentation is available at **[opensource.swofty.net](https://opensource.swofty.net)**

- [Getting Started](https://opensource.swofty.net/docs/introduction)
- [Requirements](https://opensource.swofty.net/docs/requirements)
- [Setup Guide](https://opensource.swofty.net/docs/setup/proxy)
- [Docker Deployment](https://opensource.swofty.net/docs/docker/setup)
- [Server Types Reference](https://opensource.swofty.net/docs/reference/server-types)
- [Services Reference](https://opensource.swofty.net/docs/reference/services)
- [Troubleshooting](https://opensource.swofty.net/docs/troubleshooting)

## Quick Links

- [Releases](https://github.com/Swofty-Developments/HypixelRecreation/releases)
- [Javadocs](https://swofty-developments.github.io/HypixelRecreation/)
- [Discord](https://discord.swofty.net)
- [Video Guide](https://www.youtube.com/watch?v=pxzJbjjQL-M)

## Requirements

- 16GB+ RAM
- 6+ CPU Cores
- Docker Engine/Desktop with Compose and Buildx for container deployment
- Java 25, MongoDB and Redis for manual deployment without Docker

See the [full requirements](https://opensource.swofty.net/docs/requirements) for details.

## Quick Start

```bash
# Clone the repository
git clone https://github.com/Swofty-Developments/HypixelRecreation.git
cd HypixelRecreation

# Validate and build runtime images
docker compose config --quiet
docker compose build proxy pack_server

# Start databases first
docker compose up -d --wait --wait-timeout 180 mongodb redis
```

Continue with the [staged Docker startup guide](https://opensource.swofty.net/docs/docker/setup#_3-build-and-start-in-stages) before starting application containers. If startup fails, use the installer's `--doctor` mode described there.

For setup without Docker, follow the [documentation](https://opensource.swofty.net/docs/setup/proxy).

## Related Projects

- [HypixelForums](https://github.com/Swofty-Developments/HypixelForums) - Web forum integration

## Credits

Thanks to the Minestom community and all [contributors](https://github.com/Swofty-Developments/HypixelRecreation/graphs/contributors).

## License

See the repository for license details.
