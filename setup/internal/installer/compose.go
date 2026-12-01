package installer

import (
	"fmt"
	"strings"
)

func ComposeYAML(cfg Config) string {
	var out strings.Builder
	mongoPorts := ""
	redisPorts := ""
	if cfg.ExposePorts {
		mongoPorts = `    ports:
      - "27017:27017"
`
		redisPorts = `    ports:
      - "6379:6379"
`
	}

	fmt.Fprintf(&out, `x-forwarding-env: &forwarding_env
  FORWARDING_SECRET: ${FORWARDING_SECRET:-change-me}
  JDK_JAVA_OPTIONS: ${JDK_JAVA_OPTIONS:--Xms64m -XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError}

x-game-runtime: &game_runtime
  image: game_server_prepared
  pull_policy: never
  build:
    context: .
    dockerfile: ./DockerFiles/Dockerfile.game_server
  mem_limit: ${GAME_MEMORY_LIMIT:-1536m}
  restart: ${RESTART_POLICY:-on-failure:3}
services:
  mongodb:
    image: mongo:8.0.9-noble
    mem_limit: ${MONGO_MEMORY_LIMIT:-1g}
    container_name: hypixel_mongo
    environment:
      MONGO_INITDB_DATABASE: Minestom
      MONGO_URL: hypixel_mongo
    volumes:
      - mongodb-data:/data/db
%s    networks:
      - hypixel_network
    healthcheck:
      test: ["CMD", "mongosh", "--quiet", "--eval", "quit(db.adminCommand('ping').ok === 1 ? 0 : 1)"]
      interval: 10s
      timeout: 10s
      retries: 6
      start_period: 60s
    restart: ${RESTART_POLICY:-on-failure:3}
    command: ["mongod", "--quiet"]

  redis:
    image: redis:8.12.0-trixie
    mem_limit: ${REDIS_MEMORY_LIMIT:-256m}
    container_name: hypixel_redis
    command: ["redis-server", "--appendonly", "yes"]
    volumes:
      - redis-data:/data
%s    networks:
      - hypixel_network
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 20s
    restart: ${RESTART_POLICY:-on-failure:3}

  proxy:
    build:
      context: .
      dockerfile: "./DockerFiles/Dockerfile.proxy"
    container_name: hypixel_proxy
    mem_limit: ${PROXY_MEMORY_LIMIT:-512m}
    restart: ${RESTART_POLICY:-on-failure:3}
    environment:
      <<: *forwarding_env
    ports:
      - "25565:25565"
    depends_on:
      mongodb:
        condition: service_healthy
      redis:
        condition: service_healthy
    volumes:
      - ./configuration:/app/configuration_files
    networks:
      - hypixel_network
    healthcheck:
      test: ["CMD", "nc", "-z", "localhost", "25565"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 10s

  pico_limbo:
    image: ghcr.io/quozul/picolimbo:v1.15.0-mc26.3
    container_name: pico_limbo
    mem_limit: ${LIMBO_MEMORY_LIMIT:-128m}
    restart: ${RESTART_POLICY:-on-failure:3}
    working_dir: /app/configuration_files
    command: ["pico_limbo", "--config", "/app/configuration_files/server.toml"]
    environment:
      <<: *forwarding_env
    depends_on:
      proxy:
        condition: service_healthy
    volumes:
      - ./configuration:/app/configuration_files
    networks:
      - hypixel_network

  pack_server:
    <<: *game_runtime
    container_name: hypixel_pack_server
    mem_limit: ${PACK_MEMORY_LIMIT:-768m}
    restart: ${RESTART_POLICY:-on-failure:3}
    environment:
      <<: *forwarding_env
      SERVICE_CMD: java -jar net.swofty.packer.HypixelPackServer.jar
    ports:
      - "7270:7270"
    depends_on:
      redis:
        condition: service_healthy
    volumes:
      - ./configuration:/app/configuration_files
    networks:
      - hypixel_network

`, mongoPorts, redisPorts)

	for _, server := range Deduplicate(cfg.Servers) {
		name := strings.ToLower(server)
		fmt.Fprintf(&out, `  hypixelcore_%[1]s:
    <<: *game_runtime
    container_name: hypixelcore_%[1]s
    restart: ${RESTART_POLICY:-on-failure:3}
    environment:
      <<: *forwarding_env
      SERVICE_CMD: java -jar HypixelCore.jar %[2]s
    depends_on:
      proxy:
        condition: service_healthy
    volumes:
      - ./configuration:/app/configuration_files
    networks:
      - hypixel_network

`, name, server)
	}

	for _, service := range Deduplicate(cfg.Services) {
		name := strings.ToLower(strings.TrimPrefix(service, "Service"))
		cmd := "java -jar " + service + ".jar"
		ports := ""
		if service == "ServiceAPI" && cfg.APIPort != "" {
			cmd += " --port=" + cfg.APIPort
			ports = fmt.Sprintf("    ports:\n      - %q\n", cfg.APIPort+":"+cfg.APIPort)
		}
		fmt.Fprintf(&out, `  service_%[1]s:
    <<: *game_runtime
    container_name: service_%[1]s
    mem_limit: ${SERVICE_MEMORY_LIMIT:-512m}
    restart: ${RESTART_POLICY:-on-failure:3}
    environment:
      <<: *forwarding_env
      SERVICE_CMD: %[2]s
    depends_on:
      proxy:
        condition: service_healthy
    volumes:
      - ./configuration:/app/configuration_files
%[3]s    networks:
      - hypixel_network

`, name, cmd, ports)
	}

	out.WriteString(`volumes:
  mongodb-data:
    driver: local
    name: mongo-data
  redis-data:
    driver: local
    name: redis-data

networks:
  hypixel_network:
    driver: bridge
`)
	return out.String()
}
