package installer

import (
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestReconfigureHonorsNoStartAndChecksPreflightOnce(t *testing.T) {
	for _, noStart := range []bool{true, false} {
		name := "start after build"
		if noStart {
			name = "build only"
		}
		t.Run(name, func(t *testing.T) {
			cfg := DefaultConfig()
			cfg.InstallDir = t.TempDir()
			cfg.NoStart = noStart
			var err error
			cfg.SourceRepo, err = filepath.Abs("../../..")
			if err != nil {
				t.Fatal(err)
			}
			assets := filepath.Join(t.TempDir(), "assets.zip")
			if err := os.WriteFile(assets, assetsZip(t, WorldAssetsVersion), 0o600); err != nil {
				t.Fatal(err)
			}
			t.Setenv(limboAssetsEnv, assets)
			t.Setenv("DOCKER_HOST", "tcp://test-daemon:2376")
			t.Setenv("DOCKER_CONTEXT", "")
			t.Setenv("DOCKER_DEFAULT_PLATFORM", "")
			commandsPath := filepath.Join(t.TempDir(), "commands")
			t.Setenv("TEST_COMMANDS", commandsPath)
			fakeDocker(t, `printf '%s\n' "$*" >> "$TEST_COMMANDS"
case "${1:-} ${2:-}" in
"compose version"|"buildx version"|"info ") ;;
"compose config") printf '%s' '{"services":{"redis":{"image":"redis:test","container_name":"test-redis","restart":"on-failure:3"}}}' ;;
"info --format") printf '%s' '{"OSType":"linux","Architecture":"amd64","KernelVersion":"6.8.0","MemTotal":16777216000,"NCPU":4}' ;;
"image inspect") printf '%s' 'linux/amd64' ;;
"compose build"|"compose up"|"update --restart=no"|"update --restart=on-failure:3") ;;
"inspect test-redis") printf '%s' '{"State":{"Status":"running","StartedAt":"first"}}' ;;
"logs --since") ;;
*) echo "unexpected Docker command: $*" >&2; exit 99 ;;
esac
`)
			ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
			defer cancel()
			if err := NewRunner("").Reconfigure(ctx, cfg); err != nil {
				t.Fatal(err)
			}
			data, err := os.ReadFile(commandsPath)
			if err != nil {
				t.Fatal(err)
			}
			commands := string(data)
			for _, command := range []string{"compose config --format json\n", "info --format {{json .}}\n", "compose build --pull --no-cache proxy pack_server\n"} {
				if count := strings.Count(commands, command); count != 1 {
					t.Fatalf("expected exactly one %q, got %d:\n%s", command, count, commands)
				}
			}
			if noStart {
				for _, line := range strings.Split(strings.TrimSpace(commands), "\n") {
					for _, prefix := range []string{"compose up ", "start ", "update ", "inspect ", "logs "} {
						if strings.HasPrefix(line, prefix) {
							t.Fatalf("build-only reconfiguration touched containers: %s", line)
						}
					}
				}
			} else {
				build := strings.Index(commands, "compose build --pull --no-cache proxy pack_server\n")
				start := strings.Index(commands, "compose up --no-start --no-deps --no-build redis\n")
				restore := strings.Index(commands, "update --restart=on-failure:3 test-redis\n")
				if start <= build || restore <= start {
					t.Fatalf("expected checked startup after building and then restart-policy restoration:\n%s", commands)
				}
			}
		})
	}
}
